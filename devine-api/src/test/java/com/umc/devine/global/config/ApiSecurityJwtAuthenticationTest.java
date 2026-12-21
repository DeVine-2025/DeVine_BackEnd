package com.umc.devine.global.config;

import com.umc.devine.admin.entity.Admin;
import com.umc.devine.admin.repository.AdminRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.security.CustomAuthenticationEntryPoint;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bearer 토큰 → JWT 디코딩 → 변환기 → principal로 이어지는 실제 보안 체인을 검증한다.
 *
 * <p>서명 검증(JwtDecoder)만 가짜로 바꾸고, ApiSecurityConfig의 두 체인과 변환기
 * (ClerkJwtAuthenticationConverter, AdminJwtAuthenticationConverter)는 실제 빈을 그대로 쓴다.
 * 등록되지 않은 토큰은 디코딩 실패(BadJwtException)로 처리한다.
 */
class ApiSecurityJwtAuthenticationTest extends ControllerIntegrationTestSupport {

    private static final String UNAUTHORIZED_CODE = "AUTH401_1";
    private static final String FORBIDDEN_CODE = "AUTH403_1";

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoSpyBean
    private CustomAuthenticationEntryPoint authenticationEntryPoint;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private AdminRepository adminRepository;

    private final Map<String, Jwt> issuedTokens = new HashMap<>();

    @BeforeEach
    void setUpDecoder() {
        issuedTokens.clear();
        given(jwtDecoder.decode(anyString())).willAnswer(invocation -> {
            Jwt jwt = issuedTokens.get(invocation.<String>getArgument(0));
            if (jwt == null) {
                throw new BadJwtException("invalid token");
            }
            return jwt;
        });
    }

    /** 주어진 claim을 가진 JWT를 발급한 것처럼 등록하고 토큰 문자열을 돌려준다. */
    private String issueToken(String sub, String email) {
        String token = "token-" + sub;
        Jwt.Builder builder = Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(sub)
                .claim("name", "이름-" + sub)
                .claim("image_url", "https://img.devine.com/" + sub + ".png");
        if (email != null) {
            builder.claim("email", email);
        }
        issuedTokens.put(token, builder.build());
        return token;
    }

    private ResultActions getWithBearer(String path, String token) throws Exception {
        return mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    /** 401이 컨트롤러 예외 처리가 아니라 보안 체인의 엔트리포인트에서 나왔는지 확인한다. */
    private void verifyRejectedByEntryPoint() throws Exception {
        verify(authenticationEntryPoint).commence(any(), any(), any());
    }

    @Nested
    @DisplayName("사용자 체인")
    class UserChain {

        @Test
        @DisplayName("유효한 JWT로 인증 필요 API를 호출하면 sub(clerkId)로 회원이 조회된다")
        void validJwt_resolvesMemberBySub() throws Exception {
            Member member = memberRepository.save(Member.builder()
                    .clerkId("clerk_jwt_user")
                    .name("JWT유저")
                    .nickname("jwtuser")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());
            String token = issueToken("clerk_jwt_user", "jwt@devine.com");

            getWithBearer("/api/v1/members/me", token)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.isSuccess").value(true))
                    .andExpect(jsonPath("$.result.clerkId").value("clerk_jwt_user"))
                    .andExpect(jsonPath("$.result.member.nickname").value("jwtuser"));

            getWithBearer("/api/v1/auth/me", token)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.clerkId").value("clerk_jwt_user"))
                    .andExpect(jsonPath("$.result.email").value("jwt@devine.com"))
                    .andExpect(jsonPath("$.result.memberId").value(member.getId()))
                    .andExpect(jsonPath("$.result.isRegistered").value(true));
        }

        @Test
        @DisplayName("Authorization 헤더가 없으면 401과 공통 오류 응답을 받는다")
        void noAuthorizationHeader_returns401() throws Exception {
            // /api/v1/members/me는 GET /api/v1/members/{nickname} permitAll에 걸려 보안 체인을 그냥 통과하므로
            // 인증이 필요한 /api/v1/auth/me로 엔트리포인트를 검증한다.
            mockMvc.perform(get("/api/v1/auth/me"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.isSuccess").value(false))
                    .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
            verifyRejectedByEntryPoint();
        }

        @Test
        @DisplayName("디코딩에 실패하는 토큰이면 401과 공통 오류 응답을 받는다")
        void undecodableToken_returns401() throws Exception {
            getWithBearer("/api/v1/auth/me", "forged-token")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.isSuccess").value(false))
                    .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
            verifyRejectedByEntryPoint();
        }
    }

    @Nested
    @DisplayName("관리자 체인 (/admin/**)")
    class AdminChain {

        @BeforeEach
        void setUpAdmin() {
            adminRepository.save(Admin.builder()
                    .clerkId("clerk_jwt_admin")
                    .email("admin-jwt@devine.com")
                    .build());
        }

        @Test
        @DisplayName("admin 테이블에 있는 clerkId의 JWT면 email이 달라도 200이고 관리자 레벨이 담긴다")
        void adminJwt_returns200WithLevel() throws Exception {
            // 판정이 sub만 쓰는지 보기 위해 email은 admin 테이블과 다르게 준다.
            String token = issueToken("clerk_jwt_admin", "changed-email@devine.com");

            getWithBearer("/admin/v1/auth/me", token)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.isSuccess").value(true))
                    .andExpect(jsonPath("$.result.clerkId").value("clerk_jwt_admin"))
                    .andExpect(jsonPath("$.result.email").value("changed-email@devine.com"))
                    .andExpect(jsonPath("$.result.level").value("ADMIN"));
        }

        @Test
        @DisplayName("admin 테이블에 없는 clerkId의 JWT면 403으로 거절된다")
        void nonAdminJwt_returns403() throws Exception {
            String token = issueToken("clerk_jwt_stranger", "stranger@devine.com");

            getWithBearer("/admin/v1/auth/me", token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.isSuccess").value(false))
                    .andExpect(jsonPath("$.code").value(FORBIDDEN_CODE));
        }

        @Test
        @DisplayName("email이 관리자 email과 같아도 clerkId(sub)가 다르면 403으로 거절된다")
        void sameEmailDifferentSub_returns403() throws Exception {
            String token = issueToken("clerk_jwt_impostor", "admin-jwt@devine.com");

            getWithBearer("/admin/v1/auth/me", token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(FORBIDDEN_CODE));
        }

        @Test
        @DisplayName("디코딩에 실패하는 토큰이면 401과 공통 오류 응답을 받는다")
        void undecodableToken_returns401() throws Exception {
            getWithBearer("/admin/v1/auth/me", "forged-token")
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(UNAUTHORIZED_CODE));
            verifyRejectedByEntryPoint();
        }
    }
}
