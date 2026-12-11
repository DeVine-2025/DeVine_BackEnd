package com.umc.devine.infrastructure.portone;

import io.portone.sdk.server.errors.PaymentNotFoundError;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PortOneClientTest {

    @Test
    @DisplayName("메시지가 없는 PortOne 예외는 예외 이름을 실패 사유로 남긴다")
    void describeFailure_withoutMessage_returnsExceptionName() {
        PaymentNotFoundException exception = new PaymentNotFoundException(new PaymentNotFoundError());

        assertThat(PortOneClient.describeFailure(exception)).isEqualTo("PaymentNotFoundException");
    }

    @Test
    @DisplayName("메시지가 있으면 예외 이름과 메시지를 함께 남긴다")
    void describeFailure_withMessage_returnsNameAndMessage() {
        PaymentNotFoundException exception = new PaymentNotFoundException(new PaymentNotFoundError("결제 건이 존재하지 않습니다."));

        assertThat(PortOneClient.describeFailure(exception))
                .isEqualTo("PaymentNotFoundException: 결제 건이 존재하지 않습니다.");
    }
}
