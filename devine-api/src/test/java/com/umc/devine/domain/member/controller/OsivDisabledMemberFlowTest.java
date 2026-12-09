package com.umc.devine.domain.member.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubService;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * open-in-view=false 환경에서 @CurrentMember로 받은 회원을 수정하는 API가 실제로 DB에 반영되는지 검증한다.
 *
 * IntegrationTestSupport의 클래스 레벨 @Transactional을 그대로 쓰면 요청 전체가 하나의 테스트 트랜잭션에 포함되고,
 * 그 안에서는 회원 엔티티가 항상 MANAGED 상태라 DETACHED 회원 수정 결함이 드러나지 않는다.
 * 그래서 이 클래스는 테스트 트랜잭션을 끄고(NOT_SUPPORTED) 실제 요청과 같은 트랜잭션 경계로 실행한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OsivDisabledMemberFlowTest extends ControllerIntegrationTestSupport {

    private static final String CLERK_ID = "clerk_osiv_flow";

    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberCategoryRepository memberCategoryRepository;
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
