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
import com.umc.devine.domain.project.entity.mapping.Matching;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectPart;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.repository.MatchingRepository;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 지원·제안 메시지의 HTTP 계약을 검증한다.
 * 필수 검증이 실제 요청에서 400으로 이어지는지, 프론트가 읽는 응답 필드 이름이 맞는지는
 * 서비스 테스트로는 확인되지 않는다.
 */
class MatchingMessageControllerTest extends ControllerIntegrationTestSupport {

    private static final String APPLY_URL = "/api/v1/matching/applications/projects/{projectId}";
    private static final String PROPOSE_URL = "/api/v1/matching/proposals/members/{nickname}";
    private static final String MESSAGE = "결제 도메인 경험을 살려 참여하고 싶습니다.";

    @Autowired private MemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectRequirementMemberRepository requirementMemberRepository;
    @Autowired private MatchingRepository matchingRepository;
    @Autowired private CategoryRepository categoryRepository;

    private Member developer;
    private Project project;
    private Authentication pmAuth;
    private Authentication developerAuth;

    @BeforeEach
    void setUp() {
        Member pm = saveMember("clerk_ctl_pm", "ctlpm", MemberMainType.PM);
        developer = saveMember("clerk_ctl_dev", "ctldev", MemberMainType.DEVELOPER);
        pmAuth = authOf(pm);
        developerAuth = authOf(developer);
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        project = projectRepository.save(Project.builder()
                .name("메시지 계약 테스트").content("소개").status(ProjectStatus.RECRUITING)
                .projectField(ProjectField.WEB).mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(10)).category(category).member(pm)
                .build());
        for (ProjectPart part : new ProjectPart[]{ProjectPart.BACKEND, ProjectPart.FRONTEND}) {
            project.addRequirement(requirementMemberRepository.save(ProjectRequirementMember.builder()
                    .project(project).part(part).requirementNum(2).currentCount(0)
                    .build()));
        }
    }

    private Member saveMember(String clerkId, String nickname, MemberMainType type) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(type).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private Authentication authOf(Member member) {
        return new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(member.getClerkId(), null, null, null), null, List.of());
    }

    private String json(String body) {
        return body.replace('\'', '"');
    }

    private Matching onlyMatching() {
        List<Matching> all = matchingRepository.findAll().stream()
                .filter(matching -> matching.getProject().getId().equals(project.getId()))
                .toList();
        assertThat(all).hasSize(1);
        return all.get(0);
    }

    @Test
    @DisplayName("지원: 메시지가 없거나 공백뿐이거나 500자를 넘으면 400이고 저장되지 않는다")
    void apply_invalidMessage_returns400() throws Exception {
        for (String body : List.of(
                "{'part':'BACKEND'}",
                "{'part':'BACKEND','content':null}",
                "{'part':'BACKEND','content':'   '}",
                "{'part':'BACKEND','content':'" + "가".repeat(501) + "'}")) {
            mockMvc.perform(post(APPLY_URL, project.getId()).with(authentication(developerAuth))
                            .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.result.content").exists());
        }
        assertThat(matchingRepository.findAll())
                .noneMatch(matching -> matching.getProject().getId().equals(project.getId()));
    }

    @Test
    @DisplayName("제안: 내용이 없거나 공백뿐이면 400이고 저장되지 않는다")
    void propose_invalidMessage_returns400() throws Exception {
        for (String content : List.of("", ",'content':null", ",'content':'  '")) {
            String body = "{'projectId':" + project.getId() + ",'part':'BACKEND'" + content + "}";
            mockMvc.perform(post(PROPOSE_URL, developer.getNickname()).with(authentication(pmAuth))
                            .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.result.content").exists());
        }
        assertThat(matchingRepository.findAll())
                .noneMatch(matching -> matching.getProject().getId().equals(project.getId()));
    }

    @Test
    @DisplayName("지원 메시지는 저장되고 PM·개발자 목록에 matchingMessage, part, partName으로 내려간다")
    void apply_thenListsExposeMessageFields() throws Exception {
        mockMvc.perform(post(APPLY_URL, project.getId()).with(authentication(developerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'part':'BACKEND','content':'" + MESSAGE + "'}")))
                .andExpect(status().is2xxSuccessful());

        assertThat(onlyMatching().getContent()).isEqualTo(MESSAGE);

        mockMvc.perform(get("/api/v1/matching/pm/applications").with(authentication(pmAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.developers.content[0].matchingMessage").value(MESSAGE))
                .andExpect(jsonPath("$.result.developers.content[0].part").value("BACKEND"))
                .andExpect(jsonPath("$.result.developers.content[0].partName")
                        .value(ProjectPart.BACKEND.getDisplayName()));

        mockMvc.perform(get("/api/v1/matching/developer/applications").with(authentication(developerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content[0].matchingMessage").value(MESSAGE))
                .andExpect(jsonPath("$.result.projects.content[0].content").value(MESSAGE))
                .andExpect(jsonPath("$.result.projects.content[0].part").value("BACKEND"))
                .andExpect(jsonPath("$.result.projects.content[0].partName")
                        .value(ProjectPart.BACKEND.getDisplayName()));
    }

    @Test
    @DisplayName("제안 메시지는 PM·개발자 목록에 matchingMessage, part, partName으로 내려간다")
    void propose_thenListsExposeMessageFields() throws Exception {
        String body = "{'projectId':" + project.getId() + ",'part':'FRONTEND','content':'" + MESSAGE + "'}";
        mockMvc.perform(post(PROPOSE_URL, developer.getNickname()).with(authentication(pmAuth))
                        .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().is2xxSuccessful());

        mockMvc.perform(get("/api/v1/matching/pm/proposed-developers").with(authentication(pmAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.developers.content[0].matchingMessage").value(MESSAGE))
                .andExpect(jsonPath("$.result.developers.content[0].part").value("FRONTEND"));

        mockMvc.perform(get("/api/v1/matching/developer/received-proposals").with(authentication(developerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.projects.content[0].matchingMessage").value(MESSAGE))
                .andExpect(jsonPath("$.result.projects.content[0].part").value("FRONTEND"))
                .andExpect(jsonPath("$.result.projects.content[0].partName")
                        .value(ProjectPart.FRONTEND.getDisplayName()));
    }

    @Test
    @DisplayName("포지션 변경: part만 보내면 되고, content가 딸려 와도 무시하며 저장된 메시지를 유지한다")
    void updatePart_ignoresContentAndKeepsMessage() throws Exception {
        mockMvc.perform(post(APPLY_URL, project.getId()).with(authentication(developerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'part':'BACKEND','content':'" + MESSAGE + "'}")))
                .andExpect(status().is2xxSuccessful());

        mockMvc.perform(patch(APPLY_URL, project.getId()).with(authentication(developerAuth))
                        .contentType(MediaType.APPLICATION_JSON).content(json("{'part':'FRONTEND'}")))
                .andExpect(status().isOk());
        assertThat(onlyMatching().getPart()).isEqualTo(ProjectPart.FRONTEND);

        // 지원 폼 본문을 그대로 보내는 클라이언트: 길이 제한을 넘는 content가 있어도 파트만 바뀐다
        mockMvc.perform(patch(APPLY_URL, project.getId()).with(authentication(developerAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'part':'BACKEND','content':'" + "가".repeat(501) + "'}")))
                .andExpect(status().isOk());

        Matching matching = onlyMatching();
        assertThat(matching.getPart()).isEqualTo(ProjectPart.BACKEND);
        assertThat(matching.getContent()).isEqualTo(MESSAGE);
    }

    @Test
    @DisplayName("포지션 변경: part가 없으면 400이다")
    void updatePart_withoutPart_returns400() throws Exception {
        mockMvc.perform(patch(APPLY_URL, project.getId()).with(authentication(developerAuth))
                        .contentType(MediaType.APPLICATION_JSON).content(json("{'content':'메시지만'}")))
                .andExpect(status().isBadRequest());
    }
}
