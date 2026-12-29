package com.umc.devine.global.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class CustomAuthenticationEntryPointTest {

    private final CustomAuthenticationEntryPoint entryPoint = new CustomAuthenticationEntryPoint(new ObjectMapper());

    @Test
    @DisplayName("인증 실패는 스택트레이스 없이 실패 이유·메서드·경로를 WARN 한 줄로 남긴다")
    void authFailureIsOneWarnLine(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        entryPoint.commence(new MockHttpServletRequest("GET", "/api/v1/members/me"), response,
                new BadCredentialsException("Jwt expired"));

        String line = output.getOut().lines().filter(l -> l.contains("Jwt expired")).findFirst().orElseThrow();
        assertThat(line).contains("WARN").contains("GET /api/v1/members/me").doesNotContain("ERROR");
        assertThat(output.getOut()).doesNotContain("CustomAuthenticationEntryPointTest.authFailureIsOneWarnLine(");
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @Test
    @DisplayName("실패 이유에 개행·제어 문자가 있어도 로그에 가짜 줄을 만들 수 없다")
    void reasonCannotForgeLogLines(CapturedOutput output) throws Exception {
        entryPoint.commence(new MockHttpServletRequest("GET", "/api/v1/members/me"), new MockHttpServletResponse(),
                new BadCredentialsException("bad token\nFAKE_LOG\u0085FAKE_NEL\u2028FAKE_LS\u001b[2K\u202Eesrever"));

        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
        assertThat(output.getOut()).doesNotContain("\u0085", "\u2028", "\u001b", "\u202E");
    }
}
