"""집필 AI 오케스트레이션 실행 실패 경계. 상태 코드와 고정 문구만 가진다."""

CODES = {402: 'CREDIT_LIMIT_EXCEEDED'}


class OrchestrationFailure(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status, self.code = status, CODES.get(status)


def step_status(error: Exception) -> int:
    """실패한 단계에 남길 상태(#91). Content·World 오류를 502로 닫은 실패는 원래 상태(status_code)를 남긴다: 의존 서비스 장애를 제품 실패와 구분한다."""
    return getattr(error, 'status_code', error.status)
