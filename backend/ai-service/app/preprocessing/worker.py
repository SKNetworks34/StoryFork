"""Run one claimed Content snapshot. Content alone persists inputs, results and receipts."""
import logging
import os
from concurrent.futures import ThreadPoolExecutor
from contextvars import copy_context

import httpx
from celery import Celery

from app import agent_runtime, tracing
from app.manuscript_extraction import service
from app.manuscript_extraction.errors import PreprocessingFailure
from app.manuscript_extraction.models import EpisodeText, EpisodeExtraction
from app.preprocessing.models import JobRequest

log = logging.getLogger(__name__)
# Content ManuscriptBuildService의 EPISODES_PER_EXTRACTION_BATCH(실행권 계산)와 함께 바꾼다(최초 구축 저장 계약 #840).
EPISODE_CONCURRENCY = 4

# 모델·검증의 세부 코드를 Content·화면이 아는 실패 사유로 옮긴다. 그 밖의 검증·출력 오류는 모두 AI_OUTPUT_INVALID다.
REASONS = {"MODEL_TIMEOUT": "AI_TIMEOUT", "MODEL_UNAVAILABLE": "AI_RESPONSE_UNCONFIRMED", "MODEL_NOT_CONFIGURED": "AI_REQUEST_REJECTED",
           "MODEL_INPUT_TOO_LARGE": "AI_REQUEST_REJECTED", "NO_SETTINGS_FOUND": "NO_SETTINGS_FOUND",
           "CREDIT_LIMIT_EXCEEDED": "AI_REQUEST_REJECTED"}


class _CreditLimit(Exception):
    """CreditMiddleware(status, message) 형태. ExtractionFailure와 인자 순서가 달라 따로 둔다."""
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


def callback(job: str, action: str, data: dict) -> dict:
    base = os.environ["CONTENT_SERVICE_BASE_URL"].rstrip("/")
    response = httpx.post(
        f"{base}/internal/v1/ai/manuscript-build/{job}/{action}",
        json=data, headers={"X-Internal-Token": os.environ["INTERNAL_TOKEN"]},
        timeout=httpx.Timeout(75, connect=5),
    )
    response.raise_for_status()
    return response.json()


def report_credits(job: str, *, credits: float | None = None, failed: str | None = None) -> None:
    """회원 시작 작업의 확정/해제를 InternalPreprocessingController progress로 보고한다(#9). 새 콜백을 만들지 않는다."""
    if credits is None and failed is None:
        return
    base = os.environ["CONTENT_SERVICE_BASE_URL"].rstrip("/")
    body = {"stage": "loading", "done": 0, "total": 0, "failedEpisodes": [], "failed": failed, "credits": credits}
    # ponytail: 순간 장애만 최대 2회 더 시도. Content 예약 정리 timeout은 가장 긴 전처리보다 길게.
    last: Exception | None = None
    for _ in range(3):
        try:
            httpx.post(
                f"{base}/internal/v1/preprocessing-jobs/{job}/progress",
                json=body, headers={"X-Internal-Token": os.environ["INTERNAL_TOKEN"]},
                timeout=httpx.Timeout(30, connect=5),
            ).raise_for_status()
            return
        except Exception as error:
            last = error
    log.warning("manuscript build %s credit progress failed: %s", job, last)


def reason_of(job: str, error: Exception) -> str:
    """실패 사유 코드. 세부 코드(고정 코드나 예외 종류 이름: 메시지에는 원고가 섞일 수 있다)는 로그에만 남긴다."""
    if isinstance(error, _CreditLimit):
        detail = "CREDIT_LIMIT_EXCEEDED"
    else:
        detail = str(error) if isinstance(error, PreprocessingFailure) else type(error).__name__
    log.error("manuscript build %s failed: %s", job, detail)
    return REASONS.get(detail, "AI_OUTPUT_INVALID")


def run(request: JobRequest) -> None:
    job = request.jobId
    credit = agent_runtime.CreditMiddleware(request.creditLimit, _CreditLimit) if request.creditLimit is not None else None
    token = agent_runtime.credit_hold.set(credit) if credit is not None else None
    finished = False
    try:
        with tracing.request("manuscript_extraction", session_id=job, work_id=request.workId) as trace:
            claim = callback(job, "claim", {"workId": request.workId})
            if not claim["claimed"]:
                return
            lease = {"token": claim["token"]}

            def post(action: str, data: dict) -> bool:
                # 4xx는 Content가 거절한 것이라 같은 입력은 같은 거절을 되풀이한다(False). 5xx·시간 초과는 일시 장애라 그대로 올려 재개하게 둔다.
                try:
                    callback(job, action, {**lease, **data})
                except httpx.HTTPStatusError as error:
                    if not 400 <= error.response.status_code < 500:
                        raise
                    log.error("manuscript build %s: content rejected %s (%s)", job, action, error.response.status_code)
                    return False
                return True

            def fail(episodes: list[int], reason: str) -> None:
                nonlocal finished
                trace.status = "failed"
                post("failed", {"episodes": episodes, "reason": reason})  # 거절되면 Content가 이미 실패로 기록한 것이라(원고·연결 변경) 남길 것이 없다
                if credit is not None:
                    report_credits(job, failed=reason)
                finished = True

            def send(action: str, data: dict, episodes: list[int]) -> bool:
                accepted = post(action, data)
                if not accepted:
                    fail(episodes, "CONTENT_REJECTED")
                return accepted

            if not claim["loading"]:
                # Content는 failed의 episodes가 결과가 저장되지 않은 회차 전체와 같기를 요구한다.
                missing = claim["missing"]
                unsaved, reason = [raw["number"] for raw in missing], "AI_OUTPUT_INVALID"
                with ThreadPoolExecutor(max_workers=EPISODE_CONCURRENCY) as pool:
                    for start in range(0, len(missing), EPISODE_CONCURRENCY):
                        episodes = [
                            EpisodeText.model_validate(raw) for raw in missing[start:start + EPISODE_CONCURRENCY]
                        ]
                        pending = [
                            (episode.number, pool.submit(copy_context().run, service.extract, episode))
                            for episode in episodes
                        ]
                        # ponytail: 저장 거절(return)이나 장애(예외)로 with를 빠져나가면 shutdown(wait=True)이 같은 묶음에서 실행 중인 추출(최대 3개)을 끝까지 기다리고 결과는 버린다.
                        # 그동안 모델 비용이 낭비되고 Celery 슬롯이 묶인다(추출 한 건은 70초 이상 걸릴 수 있다). 실행 중인 future는 취소할 수 없어 묶음 크기(EPISODE_CONCURRENCY)가 낭비 상한이다.
                        # shutdown(cancel_futures=True)는 대기 중인 것만 취소하는데 묶음=작업자 수라 대기가 없어 소용없다. 줄이려면 회차별 태스크로 나눈다.
                        for number, future in pending:
                            try:
                                result = future.result()
                            except Exception as error:
                                reason = reason_of(job, error)
                                continue
                            if not send("result", {"result": result.model_dump(mode="json")}, unsaved):
                                return
                            unsaved.remove(number)
                if unsaved:
                    fail(unsaved, reason)
                    return
                inputs = callback(job, "structure-input", lease)
                if not inputs["prepared"]:
                    try:
                        rows = {row.number: row for row in map(EpisodeExtraction.model_validate, inputs["results"])}
                        # 업데이트 작업이면 Content가 기존 인물의 이름·별칭을 준다(최초 구축에는 없다, #952). 없으면 호출 모양이 이전과 같다.
                        known = inputs.get("knownCharacters")
                        extra = (known,) if known else ()
                        identity = service.resolve(rows, *extra)
                        payload = service.organize(identity, rows, *extra)
                    except Exception as error:
                        fail([], reason_of(job, error))
                        return
                    if not send("structure", {"identity": identity.model_dump(mode="json"), "payload": payload.model_dump(mode="json")}, []):
                        return
            if send("load", {}, []) and credit is not None:
                report_credits(job, credits=credit.credits)
                finished = True
    finally:
        # 확정 실패(fail())만 report_credits로 해제한다. claim 거절·일시 오류로 빠지면 예약을 유지해 재시도한다.
        if token is not None:
            agent_runtime.credit_hold.reset(token)


# 회차 원고 전처리 Celery 태스크. 작품 작업 하나가 태스크 하나이며 동시 실행 수는 ai-worker 설정이 정한다.
# ponytail: acks_late 재배달은 Content claim이 거절(claimed=false)해 무해하지만 죽은 실행의 자동 재개는 아니다. 만료 뒤 사용자가 '같은 작업 재개'를 누른다.
celery = Celery("preprocessing", broker=os.environ.get("AI_CELERY_BROKER_URL"))
celery.conf.update(task_acks_late=True, worker_prefetch_multiplier=1, task_ignore_result=True)


@celery.task(name="preprocessing.run", queue="preprocessing")
def run_job(payload: dict) -> None:
    run(JobRequest.model_validate(payload))
