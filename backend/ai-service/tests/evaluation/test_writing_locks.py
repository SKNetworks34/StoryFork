"""집필 v3 평가 잠금(app/evaluation/writing/locks.py, #90): Postgres advisory lock으로 중복 접수·실행을 막고 살아 있는 실행을 안다."""
from types import SimpleNamespace

import psycopg
import pytest

from app.evaluation.writing import locks
from app.evaluation.writing.models import WritingEvaluationFailure


class FakeConnection:
    """taken에 있는 이름은 다른 연결이 잡고 있다."""
    def __init__(self, taken=()):
        self.taken, self.sql, self.closed = set(taken), [], False

    def execute(self, sql, params=()):
        self.sql.append((sql, params))
        if 'pg_try_advisory_lock' in sql:
            return SimpleNamespace(fetchone=lambda: (params[1] not in self.taken,))
        return SimpleNamespace(fetchall=lambda: [(name,) for name in params[0] if name in self.taken] if params else [])

    def close(self):
        self.closed = True


@pytest.fixture
def database(monkeypatch):
    monkeypatch.setenv('AI_CHECKPOINT_DATABASE_URL', 'postgresql://x')
    made = SimpleNamespace(connection=FakeConnection(), options=None)

    def connect(url, **options):
        made.options = options
        return made.connection
    monkeypatch.setattr(locks.psycopg, 'connect', connect)
    return made


def test_hold_keeps_every_lock_until_its_connection_closes(database):
    with locks.hold('run:qa', 'id:r1') as acquired:
        assert acquired is True and not database.connection.closed   # 세션 잠금은 연결이 열려 있는 동안 유지된다
    assert database.connection.closed
    assert [params[1] for sql, params in database.connection.sql if 'pg_try_advisory_lock' in sql] == ['run:qa', 'id:r1']


def test_the_server_is_told_to_notice_a_vanished_worker_within_about_a_minute(database):
    with locks.hold('run:qa'):
        pass
    sql = ' '.join(sql for sql, _ in database.connection.sql)
    assert database.options['autocommit'] is True   # 트랜잭션을 연 채 수십 분을 두지 않는다
    assert 'tcp_keepalives_idle' in sql and 'tcp_keepalives_interval' in sql and 'tcp_keepalives_count' in sql


def test_hold_says_so_when_any_lock_is_taken_and_gives_back_the_others(database):
    database.connection = FakeConnection(taken=['id:r1'])

    with locks.hold('run:qa', 'id:r1') as acquired:
        assert acquired is False
    assert database.connection.closed


def test_hold_gives_the_locks_back_when_the_work_inside_fails(database):
    with pytest.raises(RuntimeError):
        with locks.hold('run:qa'):
            raise RuntimeError('실행 실패')
    assert database.connection.closed


def test_held_reads_who_is_alive_without_taking_a_lock(database):
    database.connection = FakeConnection(taken=['id:r1'])

    assert locks.held(['id:r1', 'id:r2']) == {'id:r1'}
    assert not any('pg_try_advisory_lock' in sql for sql, _ in database.connection.sql) and database.connection.closed


def test_without_the_database_locks_fail_as_a_fixed_503(database, monkeypatch):
    def refused(*_, **__):
        raise psycopg.OperationalError('비밀번호 포함 원문')
    broken = FakeConnection()
    broken.execute = refused
    database.connection = broken
    for call in (lambda: locks.held(['id:r1']), lambda: locks.hold('run:qa').__enter__()):   # 연결 뒤 질의 실패
        broken.closed = False
        with pytest.raises(WritingEvaluationFailure) as error:
            call()
        assert error.value.status == 503 and '비밀번호' not in str(error.value) and broken.closed

    monkeypatch.setattr(locks.psycopg, 'connect', refused)
    with pytest.raises(WritingEvaluationFailure) as error:
        locks.held(['id:r1'])
    assert error.value.status == 503 and '비밀번호' not in str(error.value)

    monkeypatch.delenv('AI_CHECKPOINT_DATABASE_URL')
    with pytest.raises(WritingEvaluationFailure) as error:
        locks.held(['id:r1'])
    assert error.value.status == 503
