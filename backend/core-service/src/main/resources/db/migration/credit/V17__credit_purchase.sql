-- 모의 결제 주문(#8). 구독(#31)이 같은 표를 재사용한다. 구매 지급분(kind=purchase)은 expires_at에 먼 미래를 두어 소멸 스케줄러가 사실상 건드리지 않는다(원장 expires_at NOT NULL 유지).
CREATE TABLE credit_order (
    id uuid PRIMARY KEY,
    member_id uuid NOT NULL REFERENCES auth_member(id) ON DELETE CASCADE,
    product_code varchar(40) NOT NULL,
    price_krw integer NOT NULL CHECK (price_krw > 0),
    credits integer NOT NULL CHECK (credits > 0),
    status varchar(20) NOT NULL CHECK (status = 'paid'),
    order_key varchar(80) NOT NULL,
    created_at timestamptz NOT NULL,
    UNIQUE (member_id, order_key)
);
CREATE INDEX credit_order_member_created_idx ON credit_order(member_id, created_at DESC);
