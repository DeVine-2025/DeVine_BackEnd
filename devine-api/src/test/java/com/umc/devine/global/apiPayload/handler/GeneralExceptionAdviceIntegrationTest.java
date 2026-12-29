package com.umc.devine.global.apiPayload.handler;

import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 클라이언트의 잘못된 요청이 catch-all(500)로 떨어지지 않고 4xx로 응답되는지 실제 요청 경로로 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class GeneralExceptionAdviceIntegrationTest extends ControllerIntegrationTestSupport {

    private Authentication auth;

    @BeforeEach
    void setUp() {
        ClerkPrincipal principal = new ClerkPrincipal("advice-clerk", "advice@example.com", "테스트", null);
        auth = new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList());
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드는 405와 허용 메서드를 응답한다")
    void methodNotSupported() throws Exception {
        mockMvc.perform(get("/api/v1/coupon/register").with(authentication(auth)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "POST"))
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("COMMON405_1"))
                .andExpect(jsonPath("$.result").value("허용 메서드: POST"));
    }

    @Test
    @DisplayName("필수 요청 파라미터가 없으면 400과 누락된 파라미터 이름을 응답한다")
    void missingRequestParameter() throws Exception {
        mockMvc.perform(get("/api/v1/payments/channel-key").with(authentication(auth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result").value("필수 요청 파라미터 'pg'이(가) 없습니다."));
    }

    @Test
    @DisplayName("파라미터 타입이 맞지 않으면 400을 응답하고 내부 클래스 이름은 노출하지 않는다")
    void typeMismatch() throws Exception {
        mockMvc.perform(get("/api/v1/payments/channel-key").param("pg", "abc").with(authentication(auth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result", containsString("요청 파라미터 'pg'의 값이 올바르지 않습니다. 허용 값: [")))
                .andExpect(content().string(not(containsString("com.umc.devine"))));
    }

    @Test
    @DisplayName("숫자 경로 변수에 문자가 오면 400을 응답한다")
    void pathVariableTypeMismatch() throws Exception {
        mockMvc.perform(get("/api/v1/notices/abc").with(authentication(auth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result").value("요청 파라미터 'noticeId'의 값이 올바르지 않습니다."));
    }

    @Test
    @DisplayName("존재하지 않는 경로는 404를 응답한다")
    void noResourceFound() throws Exception {
        mockMvc.perform(get("/api/v1/no-such-path").with(authentication(auth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COMMON404_1"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    @DisplayName("JSON 본문 API에 지원하지 않는 Content-Type을 보내면 415와 지원 Content-Type을 응답한다")
    void mediaTypeNotSupported() throws Exception {
        mockMvc.perform(post("/api/v1/members/signup")
                        .with(authentication(auth))
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("{}"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("COMMON415_1"))
                .andExpect(jsonPath("$.result", containsString("지원 Content-Type: ")))
                .andExpect(jsonPath("$.result", containsString("application/json")))
                .andExpect(content().string(not(containsString("com.umc.devine"))))
                .andExpect(content().string(not(containsString("org.springframework"))));
    }

    @Test
    @DisplayName("인증 없이 호출되는 결제 웹훅에 필수 헤더가 없으면 400과 누락된 헤더 이름을 응답한다")
    void missingRequestHeader() throws Exception {
        mockMvc.perform(post("/api/v1/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value("COMMON400_1"))
                .andExpect(jsonPath("$.result").value("필수 요청 헤더 'Webhook-Id'이(가) 없습니다."))
                .andExpect(content().string(not(containsString("com.umc.devine"))))
                .andExpect(content().string(not(containsString("org.springframework"))));
    }

    @Test
    @DisplayName("요청 파라미터 값에 개행을 넣어도 로그에 가짜 줄을 만들 수 없다")
    void paramValueCannotForgeLogLines(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/v1/payments/channel-key").param("pg", "abc\nFAKE_LOG").with(authentication(auth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON400_1"));

        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
    }

    @Test
    @DisplayName("경로에 인코딩된 개행이 있으면 핸들러에 닿기 전에 400으로 거절된다")
    void encodedNewlineInPathIsRejected(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/api/v1/no-such-path/{x}", "a\nFAKE_LOG").with(authentication(auth)))
                .andExpect(status().isBadRequest());

        assertThat(output.getOut().lines()).noneMatch(line -> line.startsWith("FAKE_LOG"));
    }
}
