package com.umc.devine.domain.member.controller;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.infrastructure.github.GitHubService;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 닉네임으로 잔디를 조회할 때 저장된 githubUsername이 없으면 GitHub 사용자 정보를 조회한다.
 * 이 조회가 실패한 원인에 따라 오류 응답이 구분되는지 검증한다.
 */
class MemberContributionErrorTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_contribution_error";
    private static final String URL = "/api/v1/members/contriberr/contributions";

    @Autowired private MemberRepository memberRepository;

    @MockitoBean private GitHubService gitHubService;

    @BeforeEach
    void setUp() {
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
        given(gitHubService.getUserInfo(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));

        mockMvc.perform(get(URL))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER404_5"));
    }

    @Test
    @DisplayName("Clerk API 호출이 실패하면 404로 바꾸지 않고 502(AUTH502_1)로 응답한다")
    void clerkApiError_returnsBadGateway() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.CLERK_API_ERROR));

        mockMvc.perform(get(URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_1"));
    }

    @Test
    @DisplayName("GitHub API 호출이 실패하면 404로 바꾸지 않고 502(AUTH502_2)로 응답한다")
    void githubApiError_returnsBadGateway() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        mockMvc.perform(get(URL))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_2"));
    }

    @Test
    @DisplayName("GitHub 토큰 조회가 실패하면 404로 바꾸지 않고 500(AUTH500_1)으로 응답한다")
    void githubTokenFetchFailed_returnsInternalServerError() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_TOKEN_FETCH_FAILED));

        mockMvc.perform(get(URL))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("AUTH500_1"));
    }
}
