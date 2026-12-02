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
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** GitHub 연결 상태 조회에서 외부 응답이 비정상일 때의 분기 */
class MemberGithubLinkStatusEdgeCaseTest extends IntegrationTestSupport {

    private static final String CLERK_ID = "clerk_github_edge";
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
                .clerkId(CLERK_ID).name("엣지").nickname("githubEdgeUser")
                .mainType(MemberMainType.DEVELOPER).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private void linkedWithoutClerkUsername() {
        given(clerkApiClient.findGitHubToken(CLERK_ID))
                .willReturn(Optional.of(new ClerkApiClient.GitHubToken(ACCESS_TOKEN, ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.empty());
    }

    @Test
    @DisplayName("GitHub /user 응답이 null이면 저장된 username을 내려준다")
    void githubUserInfoNull_keepsSavedUsername() {
        member.updateGithubUsername("saved-account");
        linkedWithoutClerkUsername();
        given(gitHubApiClient.getUserInfo(ACCESS_TOKEN)).willReturn(null);

        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        assertThat(result.githubLinked()).isTrue();
        assertThat(result.githubUsername()).isEqualTo("saved-account");
    }

    @Test
    @DisplayName("GitHub /user 응답에 login이 없거나 공백이면 저장된 username을 내려준다")
    void githubLoginMissingOrBlank_keepsSavedUsername() {
        member.updateGithubUsername("saved-account");
        linkedWithoutClerkUsername();
        Map<String, Object> noLogin = new HashMap<>();
        noLogin.put("id", 1);
        given(gitHubApiClient.getUserInfo(ACCESS_TOKEN)).willReturn(noLogin, Map.of("login", " "));

        assertThat(memberCommandService.syncGithubLinkStatus(member).githubUsername()).isEqualTo("saved-account");
        assertThat(memberCommandService.syncGithubLinkStatus(member).githubUsername()).isEqualTo("saved-account");
        assertThat(savedGithubUsername()).isEqualTo("saved-account");
    }

    @Test
    @DisplayName("GitHub 조회가 실패하고 저장된 username도 없으면 연결됨, username null로 응답한다")
    void githubLookupFails_noSavedUsername() {
        linkedWithoutClerkUsername();
        given(gitHubApiClient.getUserInfo(ACCESS_TOKEN)).willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        assertThat(result.githubLinked()).isTrue();
        assertThat(result.githubUsername()).isNull();
        assertThat(savedGithubUsername()).isNull();
    }

    @Test
    @DisplayName("Clerk 토큰 조회가 실패하면 DB의 username이 그대로 남는다")
    void clerkTokenLookupFails_dbUnchanged() {
        member.updateGithubUsername("saved-account");
        entityManager.flush();
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willThrow(new IllegalStateException("HTTP 500"));

        assertThatThrownBy(() -> memberCommandService.syncGithubLinkStatus(member)).isInstanceOf(AuthException.class);
        assertThat(savedGithubUsername()).isEqualTo("saved-account");
    }

    @Test
    @DisplayName("GitHub 계정이 여러 개면 선택된 토큰의 계정 username을 저장한다")
    void multipleGithubAccounts_usernameMatchesSelectedToken() {
        // 실제 ClerkApiClient의 응답 처리를 그대로 쓰기 위해 mock 호출을 실제 클라이언트로 위임
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        server.expect(manyTimes(), requestTo("https://api.clerk.com/v1/users/" + CLERK_ID + "/oauth_access_tokens/oauth_github"))
                .andRespond(withSuccess("[{\"external_account_id\":\"eac_B\",\"token\":\"\"},"
                        + "{\"external_account_id\":\"eac_A\",\"token\":\"tok_A\"}]", MediaType.APPLICATION_JSON));
        server.expect(manyTimes(), requestTo("https://api.clerk.com/v1/users/" + CLERK_ID))
                .andRespond(withSuccess("{\"id\":\"" + CLERK_ID + "\",\"external_accounts\":["
                        + "{\"id\":\"eac_B\",\"provider\":\"oauth_github\",\"username\":\"account-B\"},"
                        + "{\"id\":\"eac_A\",\"provider\":\"oauth_github\",\"username\":\"account-A\"}]}", MediaType.APPLICATION_JSON));
        ClerkApiClient real = new ClerkApiClient(builder.build(), new MockEnvironment().withProperty("clerk.secret-key", "sk"));
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willAnswer(inv -> real.findGitHubToken(CLERK_ID));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, "eac_A")).willAnswer(inv -> real.findGitHubUsername(CLERK_ID, "eac_A"));

        MemberResDTO.GithubLinkStatusDTO result = memberCommandService.syncGithubLinkStatus(member);

        assertThat(result.githubUsername()).isEqualTo("account-A");
        assertThat(savedGithubUsername()).isEqualTo("account-A");
    }

    private String savedGithubUsername() {
        entityManager.flush();
        entityManager.clear();
        return memberRepository.findById(member.getId()).orElseThrow().getGithubUsername();
    }
}
