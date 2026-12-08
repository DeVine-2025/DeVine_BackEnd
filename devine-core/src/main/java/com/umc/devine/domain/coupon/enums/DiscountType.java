package com.umc.devine.domain.coupon.enums;

public enum DiscountType {
    FIXED_RATE,
    FIXED_AMOUNT,
    /** 결제 할인이 아니라 리포트 생성권을 직접 지급하는 쿠폰. discountValue = 지급할 생성권 개수. 발급(코드 등록 포함) 즉시 지급되고 사용 처리된다. */
    TICKET;

    public boolean isDiscount() {
        return this != TICKET;
    }
}
