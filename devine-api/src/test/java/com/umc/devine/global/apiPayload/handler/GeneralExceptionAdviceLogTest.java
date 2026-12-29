package com.umc.devine.global.apiPayload.handler;

import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class GeneralExceptionAdviceLogTest {

    private final GeneralExceptionAdvice advice = new GeneralExceptionAdvice();

    private static String lineWith(CapturedOutput output, String text) {
        return output.getOut().lines().filter(line -> line.contains(text)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("4xx 도메인 예외는 스택트레이스 없이 WARN 한 줄로 남긴다")
    void clientDomainErrorIsWarn(CapturedOutput output) {
        advice.handleDomainException(new DomainException(GeneralErrorReason.BAD_REQUEST));

        assertThat(lineWith(output, "COMMON400_1")).contains("WARN").doesNotContain("ERROR");
        assertThat(output.getOut()).doesNotContain("GeneralExceptionAdviceLogTest.clientDomainErrorIsWarn(");
    }

    @Test
    @DisplayName("5xx 도메인 예외는 ERROR와 스택트레이스로 남긴다")
    void serverDomainErrorIsErrorWithStack(CapturedOutput output) {
        advice.handleDomainException(new DomainException(GeneralErrorReason.INTERNAL_SERVER_ERROR));

        assertThat(lineWith(output, "COMMON500_1")).contains("ERROR");
        assertThat(output.getOut()).contains("GeneralExceptionAdviceLogTest.serverDomainErrorIsErrorWithStack(");
    }

    @Test
    @DisplayName("본문을 읽지 못하면 WARN으로 남기고, 사용자가 보낸 enum 값의 개행으로 가짜 줄을 만들 수 없다")
    void messageNotReadableIsWarnWithoutUserValue(CapturedOutput output) {
        InvalidFormatException cause = InvalidFormatException.from(null, "bad enum", "X\nFAKE_LOG", GeneralErrorReason.class);

        advice.handleHttpMessageNotReadable(
                new HttpMessageNotReadableException("bad", cause, new MockHttpInputMessage(new byte[0])));

        assertThat(lineWith(output, "HttpMessageNotReadable")).contains("WARN").doesNotContain("ERROR");
        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
    }
}
