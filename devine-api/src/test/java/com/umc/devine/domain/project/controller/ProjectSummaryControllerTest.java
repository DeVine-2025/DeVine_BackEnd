package com.umc.devine.domain.project.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.time.LocalDate;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectSummaryControllerTest extends ControllerIntegrationTestSupport {

    private static final String SUMMARY = "딱 맞는 개발자를 찾아주는 매칭 서비스";

    @Autowired private MemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ObjectMapper objectMapper;

    private Member owner;
    private UsernamePasswordAuthenticationToken auth;

    @BeforeEach
    void setUp() {
        owner = memberRepository.save(Member.builder()
                .clerkId("clerk_summary_owner").name("소개작성자").nickname("summaryowner")
                .mainType(MemberMainType.PM).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
        ClerkPrincipal principal = new ClerkPrincipal(
                owner.getClerkId(), "summaryowner@example.com", owner.getNickname(), null);
        auth = new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList());
    }

    // summary를 뺀 등록·수정 공통 본문
    private ObjectNode validBody() {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("projectField", "WEB");
        body.put("category", "ECOMMERCE");
        body.put("mode", "ONLINE");
        body.put("durationRange", "ONE_TO_THREE");
        body.put("location", "온라인");
        body.put("recruitmentDeadline", LocalDate.now().plusDays(30).toString());
        ArrayNode recruitments = body.putArray("recruitments");
        recruitments.addObject().put("position", "BACKEND").put("count", 2);
        body.put("title", "한 줄 소개 프로젝트");
        body.put("content", "프로젝트 내용입니다.");
        return body;
    }

    private String bodyWithSummary(String summary) {
        return validBody().put("summary", summary).toString();
    }

    private Project saveProject(String summary) {
        return projectRepository.save(Project.builder()
                .name("한 줄 소개 프로젝트").summary(summary).content("프로젝트 내용입니다.")
                .status(ProjectStatus.RECRUITING).projectField(ProjectField.WEB)
                .mode(ProjectMode.ONLINE).durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(30))
                .category(categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow())
                .member(owner)
                .build());
    }

    @Test
    @DisplayName("등록한 한 줄 소개가 상세와 탐색·주간 베스트 목록에 같은 값으로 내려온다")
    void createdSummaryIsReturnedByDetailAndLists() throws Exception {
        String response = mockMvc.perform(post("/api/v1/projects").with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content(bodyWithSummary("  " + SUMMARY + "  ")))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.result.summary").value(SUMMARY))
                .andReturn().getResponse().getContentAsString();
        long projectId = objectMapper.readTree(response).path("result").path("projectId").asLong();

        mockMvc.perform(get("/api/v1/projects/{projectId}", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.summary").value(SUMMARY));
        mockMvc.perform(get("/api/v1/projects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content[?(@.projectId == %d)].summary", projectId).value(SUMMARY));
        mockMvc.perform(get("/api/v1/projects/weekly-best"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects[?(@.projectId == %d)].summary", projectId).value(SUMMARY));
    }

    @Test
    @DisplayName("한 줄 소개가 없는 프로젝트는 상세에서 summary 키를 null로 내려준다")
    void projectWithoutSummaryReturnsNull() throws Exception {
        Project project = saveProject(null);

        mockMvc.perform(get("/api/v1/projects/{projectId}", project.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.summary").value((Object) null))
                .andExpect(jsonPath("$.result", org.hamcrest.Matchers.hasKey("summary")));
    }

    @Test
    @DisplayName("등록 시 한 줄 소개가 100자를 넘으면 400")
    void createWithTooLongSummary() throws Exception {
        mockMvc.perform(post("/api/v1/projects").with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content(bodyWithSummary("가".repeat(101))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.result.summary").exists());
    }

    @Test
    @DisplayName("수정 시 한 줄 소개가 100자를 넘으면 400이고 기존 값이 유지된다")
    void updateWithTooLongSummary() throws Exception {
        Project project = saveProject(SUMMARY);

        mockMvc.perform(patch("/api/v1/projects/{projectId}", project.getId()).with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content(bodyWithSummary("가".repeat(101))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.result.summary").exists());

        assertThat(projectRepository.findById(project.getId()).orElseThrow().getSummary()).isEqualTo(SUMMARY);
    }

    @Test
    @DisplayName("길이는 앞뒤 공백을 제거한 뒤 기준으로 센다: 공백을 뺀 100자는 저장된다")
    void lengthIsCountedAfterStrip() throws Exception {
        Project project = saveProject(null);
        String hundred = "가".repeat(100);

        mockMvc.perform(patch("/api/v1/projects/{projectId}", project.getId()).with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content(bodyWithSummary("  " + hundred + "  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.summary").value(hundred));
    }

    @Test
    @DisplayName("수정 요청에서 summary를 생략하면 기존 한 줄 소개를 삭제한다")
    void updateWithoutSummaryDeletes() throws Exception {
        Project project = saveProject(SUMMARY);

        mockMvc.perform(patch("/api/v1/projects/{projectId}", project.getId()).with(authentication(auth))
                        .contentType(MediaType.APPLICATION_JSON).content(validBody().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.summary").value((Object) null));

        assertThat(projectRepository.findById(project.getId()).orElseThrow().getSummary()).isNull();
    }
}
