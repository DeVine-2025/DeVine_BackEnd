package com.umc.devine.domain.payment.converter;

import com.umc.devine.domain.payment.entity.Transaction;
import com.umc.devine.infrastructure.portone.dto.PortOnePaymentResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PaymentConverterTest {

    @BeforeEach
    void requireSeoulTimeZone() {
        assumeTrue(ZoneId.systemDefault().equals(ZoneId.of("Asia/Seoul")));
    }

    @Test
    @DisplayName("PortOne의 UTC 결제 시각을 서버 시간대(KST)로 변환해 paidAt에 저장한다")
    void toTransaction_convertsUtcPaidAtToSystemZone() {
        Transaction transaction = PaymentConverter.toTransaction(response("2026-12-11T08:43:42Z"), null);

        assertThat(transaction.getPaidAt()).isEqualTo(LocalDateTime.of(2026, 12, 11, 17, 43, 42));
    }

    @Test
    @DisplayName("KST 자정을 넘기는 UTC 결제 시각은 다음 날짜로 저장된다")
    void toTransaction_utcBeforeKstMidnight_isNextDay() {
        Transaction transaction = PaymentConverter.toTransaction(response("2026-12-10T15:30:00Z"), null);

        assertThat(transaction.getPaidAt()).isEqualTo(LocalDateTime.of(2026, 12, 11, 0, 30, 0));
    }

    @Test
    @DisplayName("오프셋이 붙은 시각도 같은 순간의 서버 시간대 값으로 저장된다")
    void toTransaction_offsetPaidAt_keepsSameInstant() {
        Transaction transaction = PaymentConverter.toTransaction(response("2026-12-11T17:43:42+09:00"), null);

        assertThat(transaction.getPaidAt()).isEqualTo(LocalDateTime.of(2026, 12, 11, 17, 43, 42));
    }

    @Test
    @DisplayName("결제 시각이 없으면 paidAt은 null이다")
    void toTransaction_nullPaidAt() {
        Transaction transaction = PaymentConverter.toTransaction(response(null), null);

        assertThat(transaction.getPaidAt()).isNull();
    }

    private PortOnePaymentResponse response(String paidAt) {
        PortOnePaymentResponse.MethodDetail method = new PortOnePaymentResponse.MethodDetail(
                "PaymentMethodEasyPay", null, null, null, "TOSSPAY", null);
        return new PortOnePaymentResponse(
                "tx-1", "PAID", new PortOnePaymentResponse.AmountDetail(100L), "KRW",
                paidAt, method, "TOSSPAY_V2", null);
    }
}
