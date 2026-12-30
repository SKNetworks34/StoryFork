"""집필 v3 평가의 잠금(#90): AI 체크포인트 DB의 Postgres advisory lock. 연결이 끊기면 저절로 풀려 워커가 죽은 것을 안다.

이름은 셋이다. accept:<대상>(접수하는 동안), run:<대상>과 id:<실행 id>(워커가 실행 내내). 대상은 역할 또는 pipeline이다.
접수와 실행을 하나로 합치면 접수가 끝나기 전에 작업을 꺼낸 워커가 자기 접수에 막힌다. DB를 쓸 수 없으면 고정 문구 503이다.
"""
import os
from contextlib import contextmanager

import psycopg

from app.evaluation.writing.models import WritingEvaluationFailure

SPACE = 'writing_eval'   # 두 칸 키(hashtext 둘)라 한 칸 키를 쓰는 자동 개선 잠금과 겹치지 않는다


@contextmanager
def hold(*names: str):
    """모두 잡았으면 True, 하나라도 다른 연결이 잡고 있으면 False를 내준다. 블록을 나가면 연결을 닫아 모두 푼다."""
    connection = _connect()
    try:
        yield all(_query(connection, 'SELECT pg_try_advisory_lock(hashtext(%s), hashtext(%s))', (SPACE, name)).fetchone()[0] for name in names)
    finally:
        connection.close()


def held(names: list[str]) -> set[str]:
    """names 가운데 누군가 잡고 있는 것. 잠깐 잡아 보면 그 순간 시작하는 워커가 중복으로 판정되므로 pg_locks를 읽는다."""
    connection = _connect()
    try:
        return {name for name, in _query(connection, '''
            SELECT name FROM unnest(%s::text[]) AS name WHERE EXISTS (
              SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND granted AND objsubid = 2
                AND database = (SELECT oid FROM pg_database WHERE datname = current_database())
                AND classid = hashtext(%s)::oid AND objid = hashtext(name)::oid)''', (names, SPACE)).fetchall()}
    finally:
        connection.close()


def _query(connection, sql: str, params: tuple = ()):
    try:
        return connection.execute(sql, params)
    except psycopg.Error:   # 예외 메시지에 접속 정보가 실릴 수 있다
        raise WritingEvaluationFailure(503, '평가 잠금용 데이터베이스 질의에 실패했습니다.') from None


def _connect():
    url = os.environ.get('AI_CHECKPOINT_DATABASE_URL', '').strip()
    if not url:
        raise WritingEvaluationFailure(503, '평가 잠금용 데이터베이스 설정이 필요합니다.')
    try:
        connection = psycopg.connect(url, autocommit=True, connect_timeout=3)
    except psycopg.Error:
        raise WritingEvaluationFailure(503, '평가 잠금용 데이터베이스에 연결하지 못했습니다.') from None
    try:
        # 워커의 호스트가 통째로 사라지면 끊김 신호가 오지 않는다. DB 서버가 약 1분(30 + 10×3초) 안에 알아채 잠금을 풀게 한다(기본은 2시간 이상)
        _query(connection, "SELECT set_config('tcp_keepalives_idle', '30', false), set_config('tcp_keepalives_interval', '10', false), "
                           "set_config('tcp_keepalives_count', '3', false)")
    except WritingEvaluationFailure:
        connection.close()
        raise
    return connection
