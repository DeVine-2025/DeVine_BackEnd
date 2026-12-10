package com.umc.devine.domain.member.controller;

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
 * Clerk에는 토큰이 남아 있지만 GitHub에서 철회된 회원의 잔디를 닉네임으로 조회하는 경우를 검증한다.
 * MemberContributionErrorTest와 달리 GitHubService·GitHubApiClient는 실제 빈을 쓰고 GitHub HTTP 응답만 대체한다.
 */
class MemberContributionRevokedTokenTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_contribution_revoked";
    private static final String URL = "/api/v1/members/contribrevoked/contributions";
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
                .nickname("contribrevoked")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
        given(clerkApiClient.getGitHubAccessToken(CLERK_ID)).willReturn("revoked_token");
    }

    @Test
    @DisplayName("토큰이 철회되어 GitHub이 401로 응답하면 502가 아니라 404(MEMBER404_5)로 응답한다")
    void revokedToken_returnsUsernameNotFound() throws Exception {
        githubServer.expect(requestTo(GITHUB_USER_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER404_5"));

        githubServer.verify();
    }

    @Test
    @DisplayName("GitHub이 401 외 오류로 응답하면 404로 바꾸지 않고 502(AUTH502_2)로 응답한다")
    void githubForbidden_returnsBadGateway() throws Exception {
        githubServer.expect(requestTo(GITHUB_USER_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        mockMvc.perform(get(URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_2"));

        githubServer.verify();
    }
}
