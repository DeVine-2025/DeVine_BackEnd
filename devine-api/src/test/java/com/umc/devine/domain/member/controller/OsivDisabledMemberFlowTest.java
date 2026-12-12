package com.umc.devine.domain.member.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.GitRepoUrlRepository;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubService;
import com.umc.devine.infrastructure.github.dto.GitHubRepositoryDTO;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * open-in-view=false 환경에서 @CurrentMember로 받은 회원을 수정하는 API가 실제로 DB에 반영되는지,
 * 외부 API를 호출하는 API가 그 호출을 트랜잭션 밖에서 하는지 검증한다.
 *
 * IntegrationTestSupport의 클래스 레벨 @Transactional을 그대로 쓰면 요청 전체가 하나의 테스트 트랜잭션에 포함되고,
 * 그 안에서는 회원 엔티티가 항상 MANAGED 상태라 DETACHED 회원 수정 결함이 드러나지 않는다.
 * 그래서 이 클래스는 테스트 트랜잭션을 끄고(NOT_SUPPORTED) 실제 요청과 같은 트랜잭션 경계로 실행한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ExtendWith(OutputCaptureExtension.class)
class OsivDisabledMemberFlowTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_osiv_flow";

    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberCategoryRepository memberCategoryRepository;
    @Autowired private GitRepoUrlRepository gitRepoUrlRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    @MockitoBean private GitHubService gitHubService;
    @MockitoBean private ClerkApiClient clerkApiClient;

    private Long memberId;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        cleanup();
        memberId = memberRepository.save(Member.builder()
                .clerkId(CLERK_ID)
                .name("오시브")
                .nickname("osivbefore")
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build()).getId();
        auth = new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(CLERK_ID, "osiv@example.com", "오시브", null), null, Collections.emptyList());
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        String memberIds = "(SELECT member_id FROM member WHERE clerk_id = '" + CLERK_ID + "')";
        jdbcTemplate.update("DELETE FROM member_category WHERE member_id IN " + memberIds);
        jdbcTemplate.update("DELETE FROM contact WHERE member_id IN " + memberIds);
        jdbcTemplate.update("DELETE FROM git_repo_url WHERE member_id IN " + memberIds);
        jdbcTemplate.update("DELETE FROM member WHERE clerk_id = ?", CLERK_ID);
    }

    @Test
    @DisplayName("프로필 수정 시 닉네임과 카테고리가 DB에 반영된다")
    void patchMember_persistsChanges() throws Exception {
        MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                .nickname("osivafter")
                .body("자기소개 수정")
                .domains(new CategoryGenre[] {CategoryGenre.FINTECH, CategoryGenre.EDUCATION})
                .build();

        mockMvc.perform(patch("/api/v1/members/me")
                        .with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isOk());

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getNickname()).isEqualTo("osivafter");
        assertThat(saved.getBody()).isEqualTo("자기소개 수정");
        assertThat(memberCategoryRepository.findAllByMemberWithCategory(saved))
                .extracting(mc -> mc.getCategory().getGenre())
                .containsExactlyInAnyOrder(CategoryGenre.FINTECH, CategoryGenre.EDUCATION);
    }

    @Test
    @DisplayName("카테고리 없이 닉네임만 수정해도 DB에 반영된다")
    void patchMember_withoutDomains_persistsChanges() throws Exception {
        MemberReqDTO.UpdateMemberDTO dto = MemberReqDTO.UpdateMemberDTO.builder()
                .nickname("osivonly")
                .build();

        mockMvc.perform(patch("/api/v1/members/me")
                        .with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isOk());

        assertThat(memberRepository.findById(memberId).orElseThrow().getNickname()).isEqualTo("osivonly");
    }

    @Test
    @DisplayName("GitHub 레포 동기화 시 비어 있던 githubUsername이 DB에 저장된다")
    void syncGitRepos_persistsGithubUsername() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID)).willReturn(Map.of("login", "osiv-octocat"));
        given(gitHubService.getContributedRepositories(CLERK_ID)).willReturn(List.of());

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getGithubUsername()).isEqualTo("osiv-octocat");
    }

    @Test
    @DisplayName("GitHub 레포 동기화 시 신규 레포는 저장되고 기존 레포의 설명은 갱신된다")
    void syncGitRepos_savesNewRepoAndUpdatesExistingDescription() throws Exception {
        Member member = memberRepository.findById(memberId).orElseThrow();
        gitRepoUrlRepository.save(GitRepoUrl.builder()
                .member(member)
                .gitUrl("https://github.com/osiv/existing")
                .gitDescription("이전 설명")
                .build());
        given(gitHubService.getUserInfo(CLERK_ID)).willReturn(Map.of("login", "osiv-octocat"));
        given(gitHubService.getContributedRepositories(CLERK_ID)).willReturn(List.of(
                GitHubRepositoryDTO.builder().name("existing").htmlUrl("https://github.com/osiv/existing").description("바뀐 설명").build(),
                GitHubRepositoryDTO.builder().name("fresh").htmlUrl("https://github.com/osiv/fresh").description("새 레포").build()));

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        assertThat(gitRepoUrlRepository.findAllByMember(member))
                .extracting(GitRepoUrl::getGitUrl, GitRepoUrl::getGitDescription)
                .containsExactlyInAnyOrder(
                        tuple("https://github.com/osiv/existing", "바뀐 설명"),
                        tuple("https://github.com/osiv/fresh", "새 레포"));
    }

    @Test
    @DisplayName("GitHub 레포 동기화 시 외부 API는 트랜잭션 밖에서 호출된다")
    void syncGitRepos_callsExternalApiOutsideTransaction() throws Exception {
        List<Boolean> transactionActive = new ArrayList<>();
        given(gitHubService.getUserInfo(CLERK_ID)).willAnswer(inv -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Map.of("login", "osiv-octocat");
        });
        given(gitHubService.getContributedRepositories(CLERK_ID)).willAnswer(inv -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of();
        });

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        assertThat(transactionActive).containsExactly(false, false);
    }

    @Test
    @DisplayName("GitHub 레포 동기화 중 커밋된 다른 회원 정보 수정을 덮어쓰지 않는다")
    void syncGitRepos_doesNotOverwriteConcurrentMemberUpdate() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID)).willAnswer(inv -> {
            // 회원을 읽은 뒤 username을 저장하기 전, 외부 API 응답을 기다리는 동안 다른 요청이 비공개로 바꾸고 커밋한 상황
            jdbcTemplate.update("UPDATE member SET disclosure = false WHERE member_id = ?", memberId);
            return Map.of("login", "osiv-octocat");
        });
        given(gitHubService.getContributedRepositories(CLERK_ID)).willReturn(List.of());

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getDisclosure()).isFalse();
        assertThat(saved.getGithubUsername()).isEqualTo("osiv-octocat");
    }

    @Test
    @DisplayName("GitHub 레포 동기화 시 레포 저장이 실패해도 조회한 githubUsername은 DB에 남는다")
    void syncGitRepos_keepsGithubUsernameWhenRepoSaveFails() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID)).willReturn(Map.of("login", "osiv-octocat"));
        // git_url은 NOT NULL이라 URL이 없는 레포는 저장에 실패한다
        given(gitHubService.getContributedRepositories(CLERK_ID)).willReturn(List.of(
                GitHubRepositoryDTO.builder().name("fresh").htmlUrl("https://github.com/osiv/fresh").build(),
                GitHubRepositoryDTO.builder().name("broken").htmlUrl(null).build()));

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isInternalServerError())
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOf(DataIntegrityViolationException.class));

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getGithubUsername()).isEqualTo("osiv-octocat");
        assertThat(gitRepoUrlRepository.findAllByMember(saved)).isEmpty();
    }

    @Test
    @DisplayName("GitHub 레포 동기화 시 레포 조회가 실패하면 502로 응답하고 조회한 githubUsername은 DB에 남는다")
    void syncGitRepos_keepsGithubUsernameWhenRepoFetchFails(CapturedOutput output) throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID)).willReturn(Map.of("login", "osiv-octocat"));
        given(gitHubService.getContributedRepositories(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        mockMvc.perform(post("/api/v1/members/me/git-repos")
                        .with(authentication(auth)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AUTH502_2"));

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getGithubUsername()).isEqualTo("osiv-octocat");
        assertThat(gitRepoUrlRepository.findAllByMember(saved)).isEmpty();
        // 같은 회원에게 반복되는지 볼 수 있도록 실패 로그에 회원이 남는다
        assertThat(output.getOut()).contains("레포 조회 실패: memberId=" + memberId + ", code=AUTH502_2");
    }

    @Test
    @DisplayName("GitHub 레포 목록의 두 번째 페이지부터는 GitHub을 다시 조회하지 않고 저장된 레포만 반환한다")
    void syncGitRepos_afterFirstPage_readsSavedReposWithoutCallingGitHub() throws Exception {
        given(gitHubService.getUserInfo(CLERK_ID)).willReturn(Map.of("login", "osiv-octocat"));
        given(gitHubService.getContributedRepositories(CLERK_ID)).willReturn(List.of(
                GitHubRepositoryDTO.builder().name("one").htmlUrl("https://github.com/osiv/one").build(),
                GitHubRepositoryDTO.builder().name("two").htmlUrl("https://github.com/osiv/two").build(),
                GitHubRepositoryDTO.builder().name("three").htmlUrl("https://github.com/osiv/three").build()));

        mockMvc.perform(post("/api/v1/members/me/git-repos?page=1&size=2")
                        .with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content.length()").value(2))
                .andExpect(jsonPath("$.result.totalElements").value(3));

        mockMvc.perform(post("/api/v1/members/me/git-repos?page=2&size=2")
                        .with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content.length()").value(1))
                .andExpect(jsonPath("$.result.totalElements").value(3))
                .andExpect(jsonPath("$.result.last").value(true));

        verify(gitHubService, times(1)).getContributedRepositories(CLERK_ID);
        verify(gitHubService, times(1)).getUserInfo(CLERK_ID);
    }

    @Test
    @DisplayName("GitHub 레포 목록의 두 번째 페이지는 GitHub 조회가 불가능한 상태에서도 저장된 레포를 반환한다")
    void syncGitRepos_afterFirstPage_succeedsEvenWhenGitHubUnavailable() throws Exception {
        Member member = memberRepository.findById(memberId).orElseThrow();
        gitRepoUrlRepository.save(GitRepoUrl.builder().member(member).gitUrl("https://github.com/osiv/one").build());
        gitRepoUrlRepository.save(GitRepoUrl.builder().member(member).gitUrl("https://github.com/osiv/two").build());
        given(gitHubService.getUserInfo(CLERK_ID)).willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));
        given(gitHubService.getContributedRepositories(CLERK_ID))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        mockMvc.perform(post("/api/v1/members/me/git-repos?page=2&size=1")
                        .with(authentication(auth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content.length()").value(1));

        verify(gitHubService, never()).getContributedRepositories(CLERK_ID);
    }

    @Test
    @DisplayName("닉네임으로 잔디 조회 시 비어 있던 githubUsername이 DB에 저장되고 외부 API는 트랜잭션 밖에서 호출된다")
    void getContributionsByNickname_persistsGithubUsernameOutsideTransaction() throws Exception {
        List<Boolean> transactionActive = new ArrayList<>();
        given(gitHubService.getUserInfo(CLERK_ID)).willAnswer(inv -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Map.of("login", "osiv-octocat");
        });
        given(gitHubService.getContributionsByUsername("osiv-octocat", null, null)).willAnswer(inv -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of();
        });

        mockMvc.perform(get("/api/v1/members/osivbefore/contributions"))
                .andExpect(status().isOk());

        assertThat(transactionActive).containsExactly(false, false);
        assertThat(memberRepository.findById(memberId).orElseThrow().getGithubUsername()).isEqualTo("osiv-octocat");
    }

    @Test
    @DisplayName("내 잔디 조회 시 외부 API는 트랜잭션 밖에서 호출된다")
    void getMyContributions_callsExternalApiOutsideTransaction() throws Exception {
        List<Boolean> transactionActive = new ArrayList<>();
        given(gitHubService.getContributions(CLERK_ID, null, null)).willAnswer(inv -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of();
        });

        mockMvc.perform(get("/api/v1/members/me/contributions")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        assertThat(transactionActive).containsExactly(false);
    }

    @Test
    @DisplayName("GitHub 연결 상태 조회 시 바뀐 githubUsername이 DB에 저장된다")
    void getGithubLinkStatus_persistsGithubUsername() throws Exception {
        given(clerkApiClient.findGitHubToken(CLERK_ID))
                .willReturn(Optional.of(new ClerkApiClient.GitHubToken("token", "eac_osiv")));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, "eac_osiv")).willReturn(Optional.of("osiv-linked"));

        mockMvc.perform(get("/api/v1/members/me/github")
                        .with(authentication(auth)))
                .andExpect(status().isOk());

        Member saved = memberRepository.findById(memberId).orElseThrow();
        assertThat(saved.getGithubUsername()).isEqualTo("osiv-linked");
    }
}
