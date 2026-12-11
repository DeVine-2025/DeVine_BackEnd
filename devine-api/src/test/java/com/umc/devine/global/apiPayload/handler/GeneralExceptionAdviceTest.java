package com.umc.devine.global.apiPayload.handler;

import com.umc.devine.global.apiPayload.ApiResponse;
import com.umc.devine.global.exception.GeneralErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class GeneralExceptionAdviceTest {

    private final GeneralExceptionAdvice advice = new GeneralExceptionAdvice();

    @Test
    @DisplayName("처리되지 않은 예외는 500으로 응답하되 예외 메시지(SQL, 제약 이름 등)를 응답에 담지 않는다")
    void unhandledExceptionDoesNotExposeMessage() {
        RuntimeException ex = new RuntimeException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"member_coupon_unique_coupon_member\"]");

        ResponseEntity<ApiResponse<String>> response = advice.handleException(ex);

        assertThat(response.getStatusCode()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getStatus());
        assertThat(response.getBody().getCode()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getCode());
        assertThat(response.getBody().getResult()).isNull();
    }
}
