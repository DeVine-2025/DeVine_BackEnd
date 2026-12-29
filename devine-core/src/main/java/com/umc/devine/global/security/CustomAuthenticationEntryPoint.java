package com.umc.devine.global.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.global.exception.GeneralErrorReason;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustomAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {

        // 토큰 만료 같은 정상 상황이라 스택 없이 한 줄. 이유에는 토큰 파싱 오류 문구가 들어와 줄을 나누는 문자·제어 문자·보이지 않는 서식 문자를 지운다
        log.warn("인증 실패 - {} {}, reason: {}", request.getMethod(), request.getRequestURI(),
                String.valueOf(authException.getMessage()).replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " "));

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());

        Map<String, Object> body = Map.of(
                "isSuccess", false,
                "code", GeneralErrorReason.UNAUTHORIZED.getCode(),
                "message", GeneralErrorReason.UNAUTHORIZED.getMessage()
        );

        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
