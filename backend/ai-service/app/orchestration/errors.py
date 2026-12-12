"""집필 AI 오케스트레이션 실행 실패 경계. 상태 코드와 고정 문구만 가진다."""

CODES = {402: 'CREDIT_LIMIT_EXCEEDED'}


class OrchestrationFailure(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status, self.code = status, CODES.get(status)
