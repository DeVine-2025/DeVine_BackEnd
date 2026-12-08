package com.umc.devine.domain.coupon.helper;

import com.umc.devine.domain.coupon.entity.Coupon;
import com.umc.devine.domain.coupon.enums.DiscountType;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CouponDiscountCalculatorTest {

    private final CouponDiscountCalculator calculator = new CouponDiscountCalculator();

    private Coupon coupon(DiscountType type, long value) {
        return Coupon.builder()
                .name("쿠폰")
                .discountType(type)
                .discountValue(value)
                .issuedCount(0)
                .usedCount(0)
                .validFrom(LocalDateTime.now().minusDays(1))
                .validUntil(LocalDateTime.now().plusDays(1))
                .isActive(true)
                .build();
    }

    @Test
    @DisplayName("생성권 지급(TICKET) 쿠폰은 결제 할인 계산과 검증에서 거부된다")
    void rejectsTicketCoupon() {
        Coupon ticket = coupon(DiscountType.TICKET, 1);

        assertThatThrownBy(() -> calculator.calculate(4900, ticket, List.of(1L)))
                .isInstanceOf(CouponException.class)
                .satisfies(e -> assertThat(((CouponException) e).getReason())
                        .isEqualTo(CouponErrorReason.TICKET_COUPON_NOT_FOR_PAYMENT));
        assertThatThrownBy(() -> calculator.validate(ticket, List.of(1L)))
                .isInstanceOf(CouponException.class);
    }

    @Test
    @DisplayName("기존 할인 쿠폰 계산은 그대로 동작한다")
    void discountCouponsStillWork() {
        assertThat(calculator.calculate(10000, coupon(DiscountType.FIXED_RATE, 20), List.of(1L)).finalAmount())
                .isEqualTo(8000);
        assertThat(calculator.calculate(4900, coupon(DiscountType.FIXED_AMOUNT, 1000), List.of(1L)).finalAmount())
                .isEqualTo(3900);
    }
}
