-- 회원 요금제(#31). Free는 행 없거나 만료로 본다. 결제 기록은 credit_order(plan-pro·plan-max) 재사용.
CREATE TABLE member_plan (
    member_id uuid PRIMARY KEY REFERENCES auth_member(id) ON DELETE CASCADE,
    plan varchar(20) NOT NULL,
    started_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL
);
