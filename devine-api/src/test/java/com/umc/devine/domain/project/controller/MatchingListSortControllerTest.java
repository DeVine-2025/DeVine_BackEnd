package com.umc.devine.domain.project.controller;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.entity.ProjectRequirementMember;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectPart;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.domain.project.repository.ProjectRequirementMemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.LocalDate;
import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 매칭 목록 네 개는 최신순으로 고정이며 요청의 sort 파라미터를 쿼리에 넘기지 않는다.
 * 넘기면 엔티티에 없는 필드에서 쿼리 해석이 실패해 500이 된다.
 */
class MatchingListSortControllerTest extends ControllerIntegrationTestSupport {

    @Autowired private MemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectRequirementMemberRepository requirementMemberRepository;
    @Autowired private CategoryRepository categoryRepository;

    private Authentication pmAuth;
    private Authentication developerAuth;

    @BeforeEach
    void setUp() throws Exception {
        Member pm = saveMember("clerk_sort_pm", "sortpm", MemberMainType.PM);
        Member developer = saveMember("clerk_sort_dev", "sortdev", MemberMainType.DEVELOPER);
        pmAuth = authOf(pm);
        developerAuth = authOf(developer);
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        // 지원용·제안용 프로젝트를 하나씩 두어 네 목록 모두에 한 건씩 나오게 한다
        Project applied = saveProject("정렬 테스트 지원", pm, category);
        Project proposed = saveProject("정렬 테스트 제안", pm, category);

        mockMvc.perform(post("/api/v1/matching/applications/projects/{projectId}", applied.getId())
                        .with(authentication(developerAuth)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"part\":\"BACKEND\",\"content\":\"지원합니다\"}"))
                .andExpect(status().is2xxSuccessful());
        mockMvc.perform(post("/api/v1/matching/proposals/members/{nickname}", developer.getNickname())
                        .with(authentication(pmAuth)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectId\":" + proposed.getId()
                                + ",\"part\":\"BACKEND\",\"content\":\"제안합니다\"}"))
                .andExpect(status().is2xxSuccessful());
    }

    private Member saveMember(String clerkId, String nickname, MemberMainType type) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(type).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private Project saveProject(String name, Member pm, Category category) {
        Project project = projectRepository.save(Project.builder()
                .name(name).content("소개").status(ProjectStatus.RECRUITING)
                .projectField(ProjectField.WEB).mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(10)).category(category).member(pm)
                .build());
        project.addRequirement(requirementMemberRepository.save(ProjectRequirementMember.builder()
                .project(project).part(ProjectPart.BACKEND).requirementNum(2).currentCount(0)
                .build()));
        return project;
    }

    private Authentication authOf(Member member) {
        return new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(member.getClerkId(), null, null, null), null, List.of());
    }

    @Test
    @DisplayName("PM 목록: 존재하지 않는 정렬 필드를 보내도 500이 아니라 목록을 응답한다")
    void pmLists_unknownSortField_isIgnored() throws Exception {
        for (String url : List.of(
                "/api/v1/matching/pm/proposed-developers",
                "/api/v1/matching/pm/applications")) {
            mockMvc.perform(get(url).with(authentication(pmAuth)).param("sort", "foo"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.developers.content.length()").value(1));
        }
    }

    @Test
    @DisplayName("개발자 목록: 존재하지 않는 정렬 필드를 보내도 500이 아니라 목록을 응답한다")
    void developerLists_unknownSortField_isIgnored() throws Exception {
        for (String url : List.of(
                "/api/v1/matching/developer/received-proposals",
                "/api/v1/matching/developer/applications")) {
            mockMvc.perform(get(url).with(authentication(developerAuth)).param("sort", "foo,desc"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.projects.content.length()").value(1));
        }
    }
}
