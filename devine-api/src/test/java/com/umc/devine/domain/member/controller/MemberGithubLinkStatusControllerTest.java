package com.umc.devine.domain.member.controller;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubApiClient;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MemberGithubLinkStatusControllerTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_github_status";
    private static final String ACCOUNT_ID = "eac_github";

    @Autowired private MemberRepository memberRepository;

    @MockitoBean private ClerkApiClient clerkApiClient;
    @MockitoBean private GitHubApiClient gitHubApiClient;

    private Authentication auth;

    @BeforeEach
    void setUp() {
        memberRepository.save(Member.builder()
                .clerkId(CLERK_ID)
                .name("깃허브상태")
                .nickname("githubStatusUser")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
        auth = new UsernamePasswordAuthenticationToken(new ClerkPrincipal(CLERK_ID, null, null, null), null, List.of());
    }

    @Test
    @DisplayName("로그인하지 않으면 401")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/members/me/github"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("연결 상태와 username을 MEMBER200_14로 응답한다")
    void returnsLinkStatus() throws Exception {
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken("gho_test_token", ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.of("octocat"));

        mockMvc.perform(get("/api/v1/members/me/github").with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("MEMBER200_14"))
                .andExpect(jsonPath("$.result.githubLinked").value(true))
                .andExpect(jsonPath("$.result.githubUsername").value("octocat"));
    }

    @Test
    @DisplayName("연결되지 않았으면 githubLinked=false, githubUsername=null 필드로 응답한다")
    void notLinked_returnsFalseAndNullUsername() throws Exception {
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/members/me/github").with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.githubLinked").value(false))
                .andExpect(jsonPath("$.result.githubUsername").hasJsonPath())
                .andExpect(jsonPath("$.result.githubUsername").value(nullValue()));
    }

    @Test
    @DisplayName("Clerk 호출이 실패하면 502 AUTH502_1로 응답한다")
    void clerkFailure_returnsBadGateway() throws Exception {
        given(clerkApiClient.findGitHubToken(CLERK_ID))
                .willThrow(new IllegalStateException("Clerk GitHub 토큰 조회 실패: HTTP 500"));

        mockMvc.perform(get("/api/v1/members/me/github").with(authentication(auth)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_1"));
    }
}
