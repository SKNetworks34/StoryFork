"""이어쓰기 제안 실행 실패 경계."""

CODES = {402: 'CREDIT_LIMIT_EXCEEDED'}


class ProviderFailure(Exception):
    def __init__(self, status: int = 502, message: str = ''):
        super().__init__(message or 'provider failure')
        self.status, self.code = status, CODES.get(status)
