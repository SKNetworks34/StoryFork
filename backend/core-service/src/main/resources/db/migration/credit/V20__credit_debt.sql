-- AI 사용 후 차감(#68, DEC-70): 예약분보다 실사용이 클 때 회원별 부채. 지급분 remaining은 음수가 되지 않는다.
CREATE TABLE credit_debt (
    member_id uuid PRIMARY KEY REFERENCES auth_member(id) ON DELETE CASCADE,
    amount numeric(19, 4) NOT NULL CHECK (amount >= 0)
);
