package com.umc.devine.global.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.global.apiPayload.ApiResponse;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@ExtendWith(OutputCaptureExtension.class)
class RealtimeExceptionAdviceTest {

    private final RealtimeExceptionAdvice advice = new RealtimeExceptionAdvice();

    @Test
    @DisplayName("처리되지 않은 예외는 500으로 응답하되 예외 메시지(SQL, 제약 이름 등)를 응답에 담지 않는다")
    void unhandledExceptionDoesNotExposeMessage() {
        RuntimeException ex = new RuntimeException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"chat_room_member_unique\"]");

        ResponseEntity<ApiResponse<String>> response = advice.handleException(ex);

        assertThat(response.getStatusCode()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getStatus());
        assertThat(response.getBody().getCode()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getCode());
        assertThat(response.getBody().getResult()).isNull();
    }

    private static String lineWith(CapturedOutput output, String text) {
        return output.getOut().lines().filter(line -> line.contains(text)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("4xx 도메인 예외는 스택트레이스 없이 WARN 한 줄로 남긴다")
    void clientDomainErrorIsWarn(CapturedOutput output) {
        advice.handleDomainException(new DomainException(GeneralErrorReason.BAD_REQUEST));

        assertThat(lineWith(output, "COMMON400_1")).contains("WARN").doesNotContain("ERROR");
        assertThat(output.getOut()).doesNotContain("RealtimeExceptionAdviceTest.clientDomainErrorIsWarn(");
    }

    @Test
    @DisplayName("5xx 도메인 예외는 ERROR와 스택트레이스로 남긴다")
    void serverDomainErrorIsErrorWithStack(CapturedOutput output) {
        advice.handleDomainException(new DomainException(GeneralErrorReason.INTERNAL_SERVER_ERROR));

        assertThat(lineWith(output, "COMMON500_1")).contains("ERROR");
        assertThat(output.getOut()).contains("RealtimeExceptionAdviceTest.serverDomainErrorIsErrorWithStack(");
    }

    @Test
    @DisplayName("파라미터 값에 개행이 있어도 로그에 가짜 줄을 만들 수 없다")
    void typeMismatchValueCannotForgeLogLines(CapturedOutput output) throws Exception {
        MethodParameter param = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);

        advice.handleTypeMismatch(new MethodArgumentTypeMismatchException("1\nFAKE_LOG", Long.class, "roomId", param, null));

        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
    }

    @Test
    @DisplayName("본문의 enum 값에 개행이 있어도 로그에 가짜 줄을 만들 수 없다")
    void messageNotReadableCannotForgeLogLines(CapturedOutput output) {
        Throwable cause = catchThrowable(() -> new ObjectMapper().readValue("\"X\\nFAKE_LOG\"", GeneralErrorReason.class));

        advice.handleHttpMessageNotReadable(
                new HttpMessageNotReadableException("JSON parse error: " + cause.getMessage(), cause, new MockHttpInputMessage(new byte[0])));

        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
    }
}
