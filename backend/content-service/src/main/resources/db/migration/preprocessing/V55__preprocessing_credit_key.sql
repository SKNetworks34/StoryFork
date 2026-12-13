-- 회원 시작 최초 구축 예약 키. 재시도마다 새 키를 써 닫힌 예약(RESERVATION_CLOSED)을 피한다(#52).
ALTER TABLE preprocessing_job ADD COLUMN credit_key varchar(200);
