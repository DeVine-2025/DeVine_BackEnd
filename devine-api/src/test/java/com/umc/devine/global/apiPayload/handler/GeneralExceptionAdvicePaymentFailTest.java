package com.umc.devine.global.apiPayload.handler;

import com.umc.devine.domain.payment.exception.PaymentException;
import com.umc.devine.domain.payment.exception.code.PaymentErrorReason;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class GeneralExceptionAdvicePaymentFailTest {

    private final GeneralExceptionAdvice advice = new GeneralExceptionAdvice();

    private static long markers(CapturedOutput output) {
        return output.getOut().lines().filter(line -> line.contains("PAYMENT_FAIL")).count();
    }

    @Test
    @DisplayName("결제 서버 쪽 실패와 소유자 불일치는 PAYMENT_FAIL을 남긴다")
    void logsServerSideAndMismatch(CapturedOutput output) {
        advice.handleDomainException(new PaymentException(PaymentErrorReason.CREDIT_UPDATE_FAILED));
        advice.handleDomainException(new PaymentException(PaymentErrorReason.PORTONE_API_ERROR));
        advice.handleDomainException(new PaymentException(PaymentErrorReason.PAYMENT_OWNER_MISMATCH));

        assertThat(markers(output)).isEqualTo(3);
    }

    @Test
    @DisplayName("요청 금액 오류·없는 결제번호 같은 사용자 오류와 결제 밖 오류는 남기지 않는다")
    void ignoresUserErrorsAndOtherDomains(CapturedOutput output) {
        advice.handleDomainException(new PaymentException(PaymentErrorReason.ALREADY_PROCESSED_PAYMENT));
        advice.handleDomainException(new PaymentException(PaymentErrorReason.DUPLICATE_TICKET_PRODUCT));
        advice.handleDomainException(new PaymentException(PaymentErrorReason.AMOUNT_MISMATCH));
        advice.handleDomainException(new PaymentException(PaymentErrorReason.PORTONE_PAYMENT_NOT_FOUND));
        advice.handleDomainException(new DomainException(GeneralErrorReason.INTERNAL_SERVER_ERROR));

        assertThat(markers(output)).isZero();
    }
}
