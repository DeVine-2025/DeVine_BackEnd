package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubApiClient;
import com.umc.devine.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class MemberGithubLinkStatusTest extends IntegrationTestSupport {

    private static final String CLERK_ID = "clerk_github_link";
    private static final String ACCESS_TOKEN = "gho_test_token";
    private static final String ACCOUNT_ID = "eac_github";

    @Autowired private MemberCommandService memberCommandService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private EntityManager entityManager;

    @MockitoBean private ClerkApiClient clerkApiClient;
    @MockitoBean private GitHubApiClient gitHubApiClient;

    private Member member;

    @BeforeEach
    void setUp() {
        member = memberRepository.save(Member.builder()
                .clerkId(CLERK_ID)
                .name("깃허브연결")
                .nickname("githubLinkUser")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }

    @Test
    @DisplayName("연결된 경우 Clerk의 username을 내려주고 DB에 저장한다")
    void linked_savesClerkUsername() {
        // given
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.of("octocat"));

        // when
        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        // then
        assertThat(result.githubLinked()).isTrue();
        assertThat(result.githubUsername()).isEqualTo("octocat");
        assertThat(savedGithubUsername()).isEqualTo("octocat");
        verify(gitHubApiClient, never()).getUserInfo(anyString());
    }

    @Test
    @DisplayName("GitHub 계정이 바뀌었으면 저장된 username을 새 값으로 갱신한다")
    void linked_updatesChangedUsername() {
        // given
        member.updateGithubUsername("old-account");
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.of("new-account"));

        // when
        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        // then
        assertThat(result.githubUsername()).isEqualTo("new-account");
        assertThat(savedGithubUsername()).isEqualTo("new-account");
    }

    @Test
    @DisplayName("연결이 끊겼으면 false를 내려주고 저장된 username을 비운다")
    void notLinked_clearsUsername() {
        // given
        member.updateGithubUsername("old-account");
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.empty());

        // when
        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        // then
        assertThat(result.githubLinked()).isFalse();
        assertThat(result.githubUsername()).isNull();
        assertThat(savedGithubUsername()).isNull();
        verify(clerkApiClient, never()).findGitHubUsername(anyString(), any());
    }

    @Test
    @DisplayName("Clerk 정보에 username이 없으면 GitHub /user의 login을 사용한다")
    void linked_noClerkUsername_usesGithubLogin() {
        // given
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.empty());
        given(gitHubApiClient.getUserInfo(ACCESS_TOKEN)).willReturn(Map.of("login", "github-login"));

        // when
        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        // then
        assertThat(result.githubLinked()).isTrue();
        assertThat(result.githubUsername()).isEqualTo("github-login");
        assertThat(savedGithubUsername()).isEqualTo("github-login");
    }

    @Test
    @DisplayName("GitHub /user 조회도 실패하면 저장된 username을 그대로 내려준다")
    void linked_githubLookupFails_keepsSavedUsername() {
        // given
        member.updateGithubUsername("saved-account");
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.empty());
        given(gitHubApiClient.getUserInfo(ACCESS_TOKEN))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        // when
        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        // then
        assertThat(result.githubLinked()).isTrue();
        assertThat(result.githubUsername()).isEqualTo("saved-account");
        assertThat(savedGithubUsername()).isEqualTo("saved-account");
    }

    @Test
    @DisplayName("Clerk 토큰 조회가 실패하면 AUTH502_1로 응답하고 저장된 username은 그대로 둔다")
    void clerkTokenLookupFails_throwsClerkApiError() {
        // given
        member.updateGithubUsername("saved-account");
        given(clerkApiClient.findGitHubToken(CLERK_ID))
                .willThrow(new IllegalStateException("Clerk GitHub 토큰 조회 실패: HTTP 500"));

        // when & then
        assertThatThrownBy(() -> memberCommandService.syncGithubLinkStatus(member))
                .isInstanceOf(AuthException.class)
                .satisfies(e -> assertThat(((AuthException) e).getReason()).isEqualTo(AuthErrorReason.CLERK_API_ERROR));
        assertThat(member.getGithubUsername()).isEqualTo("saved-account");
    }

    @Test
    @DisplayName("Clerk 사용자 조회가 실패하면 AUTH502_1로 응답한다")
    void clerkUserLookupFails_throwsClerkApiError() {
        // given
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID))
                .willThrow(new IllegalStateException("Clerk 사용자 조회 실패"));

        // when & then
        assertThatThrownBy(() -> memberCommandService.syncGithubLinkStatus(member))
                .isInstanceOf(AuthException.class)
                .satisfies(e -> assertThat(((AuthException) e).getReason()).isEqualTo(AuthErrorReason.CLERK_API_ERROR));
    }

    // 영속성 컨텍스트를 비우고 DB에서 다시 읽어 실제 저장 여부를 확인
    private String savedGithubUsername() {
        entityManager.flush();
        entityManager.clear();
        return memberRepository.findById(member.getId()).orElseThrow().getGithubUsername();
    }
}
