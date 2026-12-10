package com.umc.devine.domain.member.controller;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 닉네임으로 잔디를 조회할 때 저장된 githubUsername이 없으면 GitHub 사용자 정보를 조회한다.
 * 이 조회가 실패한 원인에 따라 오류 응답이 구분되는지 검증한다.
 * GitHubService·GitHubApiClient는 실제 빈을 쓰고, Clerk 토큰 조회(ClerkApiClient)와 GitHub HTTP 응답만 대체한다.
 * 상태 코드별 예외 분류는 GitHubApiClientHttpTest에서 검증하고, 여기서는 401과 403만 대표로 확인한다.
 */
class MemberContributionErrorTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_contribution_error";
    private static final String URL = "/api/v1/members/contriberr/contributions";
    private static final String GITHUB_USER_URL = "https://api.github.com/user";

    private static MockRestServiceServer githubServer;

    @Autowired private MemberRepository memberRepository;

    @MockitoBean private ClerkApiClient clerkApiClient;

    @TestBean(name = "externalApiRestClient")
    private RestClient externalApiRestClient;

    static RestClient externalApiRestClient() {
        RestClient.Builder builder = RestClient.builder();
        githubServer = MockRestServiceServer.bindTo(builder).build();
        return builder.build();
    }

    @BeforeEach
    void setUp() {
        githubServer.reset();
        memberRepository.save(Member.builder()
                .clerkId(CLERK_ID)
                .name("잔디")
                .nickname("contriberr")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }

    @Test
    @DisplayName("GitHub 연동 정보가 없으면 404(MEMBER404_5)로 응답한다")
    void githubNotLinked_returnsUsernameNotFound() throws Exception {
        clerkTokenLookupFails(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND);

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER404_5"));
    }

    @Test
    @DisplayName("저장된 토큰이 철회되어 GitHub이 401로 응답하면 502가 아니라 404(MEMBER404_5)로 응답한다")
    void revokedToken_returnsUsernameNotFound() throws Exception {
        githubUserRespondsWith(HttpStatus.UNAUTHORIZED);

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER404_5"));

        githubServer.verify();
    }

    @Test
    @DisplayName("GitHub이 401 외 오류(403)로 응답하면 404로 바꾸지 않고 502(AUTH502_2)로 응답한다")
    void githubForbidden_returnsBadGateway() throws Exception {
        githubUserRespondsWith(HttpStatus.FORBIDDEN);

        mockMvc.perform(get(URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_2"));

        githubServer.verify();
    }

    @Test
    @DisplayName("Clerk API 호출이 실패하면 404로 바꾸지 않고 502(AUTH502_1)로 응답한다")
    void clerkApiError_returnsBadGateway() throws Exception {
        clerkTokenLookupFails(AuthErrorReason.CLERK_API_ERROR);

        mockMvc.perform(get(URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_1"));
    }

    @Test
    @DisplayName("GitHub 토큰 조회가 실패하면 404로 바꾸지 않고 500(AUTH500_1)으로 응답한다")
    void githubTokenFetchFailed_returnsInternalServerError() throws Exception {
        clerkTokenLookupFails(AuthErrorReason.GITHUB_TOKEN_FETCH_FAILED);

        mockMvc.perform(get(URL))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("AUTH500_1"));
    }

    // 토큰을 얻기 전에 Clerk 단계에서 실패하는 경우
    private void clerkTokenLookupFails(AuthErrorReason reason) {
        given(clerkApiClient.getGitHubAccessToken(CLERK_ID)).willThrow(new AuthException(reason));
    }

    // Clerk는 토큰을 반환하고, 그 토큰으로 호출한 GitHub /user가 오류로 응답하는 경우
    private void githubUserRespondsWith(HttpStatus status) {
        given(clerkApiClient.getGitHubAccessToken(CLERK_ID)).willReturn("github_token");
        githubServer.expect(requestTo(GITHUB_USER_URL)).andRespond(withStatus(status));
    }
}
