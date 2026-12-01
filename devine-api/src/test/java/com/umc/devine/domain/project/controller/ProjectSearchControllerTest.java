package com.umc.devine.domain.project.controller;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("프로젝트 목록 조회 HTTP 계약")
class ProjectSearchControllerTest extends ControllerIntegrationTestSupport {

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @BeforeEach
    void setUp() {
        Member pm = memberRepository.save(Member.builder()
                .clerkId("clerk_pm_search")
                .name("PM검색")
                .nickname("pmsearch")
                .mainType(MemberMainType.PM)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        // 등록 순서를 상태 순서와 반대로 둔다
        for (ProjectStatus status : new ProjectStatus[]{
                ProjectStatus.COMPLETED, ProjectStatus.IN_PROGRESS, ProjectStatus.RECRUITING,
                ProjectStatus.CLOSED, ProjectStatus.DEADLINE_PASSED, ProjectStatus.DELETED}) {
            projectRepository.save(Project.builder()
                    .name(status.name())
                    .content("내용")
                    .status(status)
                    .projectField(ProjectField.WEB)
                    .mode(ProjectMode.ONLINE)
                    .durationRange(DurationRange.ONE_TO_THREE)
                    .location("온라인")
                    .recruitmentDeadline(LocalDate.now().plusDays(30))
                    .category(category)
                    .member(pm)
                    .build());
        }
    }

    @Test
    @DisplayName("파라미터 없이 조회하면 모집 중 → 진행 중 → 완료 순으로 세 상태만 내려준다")
    void search_defaultStatusesAndOrder() throws Exception {
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content.length()").value(3))
                .andExpect(jsonPath("$.result.projects.content[0].status").value("RECRUITING"))
                .andExpect(jsonPath("$.result.projects.content[1].status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.result.projects.content[2].status").value("COMPLETED"));
    }

    @Test
    @DisplayName("statuses를 반복 파라미터로 보내면 해당 상태만 내려준다")
    void search_statusesRepeatedParams() throws Exception {
        mockMvc.perform(get("/api/v1/projects")
                        .param("statuses", "COMPLETED")
                        .param("statuses", "IN_PROGRESS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content.length()").value(2))
                .andExpect(jsonPath("$.result.projects.content[0].status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.result.projects.content[1].status").value("COMPLETED"));
    }

    @Test
    @DisplayName("statuses를 쉼표로 이어 보내도 해당 상태만 내려준다")
    void search_statusesCommaSeparated() throws Exception {
        mockMvc.perform(get("/api/v1/projects").param("statuses", "RECRUITING,COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content.length()").value(2))
                .andExpect(jsonPath("$.result.projects.content[0].status").value("RECRUITING"))
                .andExpect(jsonPath("$.result.projects.content[1].status").value("COMPLETED"));
    }

    @Test
    @DisplayName("statuses를 빈 값으로 보내면 생략한 것과 같이 세 상태를 내려준다")
    void search_blankStatuses() throws Exception {
        mockMvc.perform(get("/api/v1/projects").param("statuses", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content.length()").value(3));
    }

    @Test
    @DisplayName("같은 상태를 중복해 보내도 한 번 보낸 것과 같다")
    void search_duplicatedStatuses() throws Exception {
        mockMvc.perform(get("/api/v1/projects")
                        .param("statuses", "RECRUITING")
                        .param("statuses", "RECRUITING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content.length()").value(1))
                .andExpect(jsonPath("$.result.projects.totalElements").value(1))
                .andExpect(jsonPath("$.result.projects.content[0].status").value("RECRUITING"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECRUITING,", ",RECRUITING", ","})
    @DisplayName("쉼표로 이은 statuses에 빈 원소가 섞이면 400을 돌려준다")
    void search_rejectsBlankElementInCommaSeparated(String statuses) throws Exception {
        mockMvc.perform(get("/api/v1/projects").param("statuses", statuses))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.isSuccess").value(false));
    }

    @Test
    @DisplayName("반복 파라미터 statuses에 빈 값이 섞이면 400을 돌려준다")
    void search_rejectsBlankElementInRepeatedParams() throws Exception {
        mockMvc.perform(get("/api/v1/projects")
                        .param("statuses", "")
                        .param("statuses", "RECRUITING"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.isSuccess").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLOSED", "DEADLINE_PASSED", "DELETED", "RECRUITING,CLOSED", "NOT_A_STATUS"})
    @DisplayName("허용되지 않는 상태를 보내면 400을 돌려준다")
    void search_rejectsNotListableStatuses(String statuses) throws Exception {
        mockMvc.perform(get("/api/v1/projects").param("statuses", statuses))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.isSuccess").value(false));
    }
}
