-- 생성권 지급 쿠폰(TICKET) 타입 추가: discount_value = 지급할 리포트 생성권 개수
ALTER TABLE coupon DROP CONSTRAINT coupon_discount_type_check;
ALTER TABLE coupon
    ADD CONSTRAINT coupon_discount_type_check CHECK (discount_type IN ('FIXED_RATE', 'FIXED_AMOUNT', 'TICKET'));
