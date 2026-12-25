package com.umc.devine.domain.project.controller;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.notification.entity.Notification;
import com.umc.devine.domain.notification.enums.NotificationType;
import com.umc.devine.domain.notification.repository.NotificationRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.entity.ProjectRequirementMember;
import com.umc.devine.domain.project.entity.mapping.Matching;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectPart;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.enums.mapping.MatchingDecision;
import com.umc.devine.domain.project.enums.mapping.MatchingStatus;
import com.umc.devine.domain.project.enums.mapping.MatchingType;
import com.umc.devine.domain.project.repository.MatchingRepository;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.domain.project.repository.ProjectRequirementMemberRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 개발자의 지원 취소를 검증한다.
 * 취소는 PM 알림과 마감일 지난 프로젝트의 자동 마감까지 이어진다.
 */
class MatchingCancelControllerTest extends ControllerIntegrationTestSupport {

    private static final String CANCEL_URL = "/api/v1/matching/applications/projects/{projectId}/cancel";

    @Autowired private MemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectRequirementMemberRepository requirementMemberRepository;
    @Autowired private MatchingRepository matchingRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private EntityManager entityManager;

    private Member pm;
    private Member developer;
    private Authentication developerAuth;
    private Category category;

    @BeforeEach
    void setUp() {
        pm = saveMember("clerk_cancel_pm", "cancelpm", MemberMainType.PM);
        developer = saveMember("clerk_cancel_dev", "canceldev", MemberMainType.DEVELOPER);
        developerAuth = new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(developer.getClerkId(), null, null, null), null, List.of());
        category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();
    }

    private Member saveMember(String clerkId, String nickname, MemberMainType type) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(type).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private Project saveProject(ProjectStatus status, LocalDate deadline) {
        Project project = projectRepository.save(Project.builder()
                .name("지원 취소 테스트").content("소개").status(status)
                .projectField(ProjectField.WEB).mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(deadline).category(category).member(pm)
                .build());
        project.addRequirement(requirementMemberRepository.save(ProjectRequirementMember.builder()
                .project(project).part(ProjectPart.BACKEND).requirementNum(2).currentCount(0)
                .build()));
        return project;
    }

    private Project saveRecruitingProject() {
        return saveProject(ProjectStatus.RECRUITING, LocalDate.now().plusDays(10));
    }

    private Matching saveApplication(Project project, Member applicant,
                                     MatchingStatus status, MatchingDecision decision) {
        return matchingRepository.save(Matching.builder()
                .project(project).member(applicant).matchingType(MatchingType.APPLY)
                .status(status).decision(decision).part(ProjectPart.BACKEND).content("참여하고 싶습니다.")
                .build());
    }

    private Matching savePendingApplication(Project project, Member applicant) {
        return saveApplication(project, applicant, MatchingStatus.PENDING, MatchingDecision.PENDING);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private MatchingStatus statusOf(Matching matching) {
        return matchingRepository.findById(matching.getId()).orElseThrow().getStatus();
    }

    private List<Notification> notificationsTo(Member receiver) {
        return notificationRepository.findAll().stream()
                .filter(notification -> notification.getReceiver().getId().equals(receiver.getId()))
                .toList();
    }

    @Test
    @DisplayName("대기 중인 지원을 취소하면 CANCELLED가 되고 PM에게 지원 취소 알림이 간다")
    void cancel_pending_cancelsAndNotifiesPm() throws Exception {
        Project project = saveRecruitingProject();
        Matching application = savePendingApplication(project, developer);

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("MATCHING200_1"))
                .andExpect(jsonPath("$.result.matchingId").value(application.getId()))
                .andExpect(jsonPath("$.result.status").value("CANCELLED"));

        flushAndClear();
        assertThat(statusOf(application)).isEqualTo(MatchingStatus.CANCELLED);
        assertThat(projectRepository.findById(project.getId()).orElseThrow().getStatus())
                .isEqualTo(ProjectStatus.RECRUITING);
        assertThat(notificationsTo(pm))
                .extracting(Notification::getType, n -> n.getSender().getId(), Notification::getReferenceId)
                .containsExactly(tuple(
                        NotificationType.MATCHING_APPLICATION_CANCELLED, developer.getId(), application.getId()));
    }

    @Test
    @DisplayName("이미 수락된 지원은 취소할 수 없고 상태와 알림이 그대로다")
    void cancel_accepted_returns400() throws Exception {
        Project project = saveRecruitingProject();
        Matching accepted = saveApplication(
                project, developer, MatchingStatus.COMPLETED, MatchingDecision.ACCEPT);

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MATCHING400_5"));

        flushAndClear();
        assertThat(statusOf(accepted)).isEqualTo(MatchingStatus.COMPLETED);
        assertThat(notificationsTo(pm)).isEmpty();
    }

    /**
     * 거절은 상태를 CANCELLED로 바꾸므로, 취소 대상을 찾을 때(CANCELLED 제외) 걸리지 않아
     * INVALID_STATUS_TRANSITION이 아니라 MATCHING_NOT_FOUND가 된다.
     */
    @Test
    @DisplayName("이미 거절된 지원은 취소 대상으로 찾지 않아 404다")
    void cancel_rejected_returns404() throws Exception {
        Project project = saveRecruitingProject();
        Matching rejected = saveApplication(
                project, developer, MatchingStatus.CANCELLED, MatchingDecision.REJECT);

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCHING404_3"));

        flushAndClear();
        assertThat(matchingRepository.findById(rejected.getId()).orElseThrow().getDecision())
                .isEqualTo(MatchingDecision.REJECT);
        assertThat(notificationsTo(pm)).isEmpty();
    }

    @Test
    @DisplayName("지원 내역이 없으면 404다")
    void cancel_withoutApplication_returns404() throws Exception {
        Project project = saveRecruitingProject();

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCHING404_3"));
    }

    @Test
    @DisplayName("없는 프로젝트면 404다")
    void cancel_unknownProject_returns404() throws Exception {
        mockMvc.perform(patch(CANCEL_URL, Long.MAX_VALUE).with(authentication(developerAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MATCHING404_1"));
    }

    @Test
    @DisplayName("마감일이 지난 프로젝트에서 마지막 대기 지원을 취소하면 프로젝트가 마감된다")
    void cancel_lastPendingOnDeadlinePassed_closesProject() throws Exception {
        Project project = saveProject(ProjectStatus.DEADLINE_PASSED, LocalDate.now().minusDays(1));
        savePendingApplication(project, developer);

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isOk());

        flushAndClear();
        Project reloaded = projectRepository.findById(project.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ProjectStatus.CLOSED);
        assertThat(reloaded.getClosedAt()).isNotNull();
    }

    @Test
    @DisplayName("마감일이 지난 프로젝트라도 다른 대기 지원이 남아 있으면 마감하지 않는다")
    void cancel_otherPendingRemains_keepsDeadlinePassed() throws Exception {
        Project project = saveProject(ProjectStatus.DEADLINE_PASSED, LocalDate.now().minusDays(1));
        Matching mine = savePendingApplication(project, developer);
        Member anotherDeveloper = saveMember("clerk_cancel_dev2", "canceldev2", MemberMainType.DEVELOPER);
        Matching others = savePendingApplication(project, anotherDeveloper);

        mockMvc.perform(patch(CANCEL_URL, project.getId()).with(authentication(developerAuth)))
                .andExpect(status().isOk());

        flushAndClear();
        assertThat(statusOf(mine)).isEqualTo(MatchingStatus.CANCELLED);
        assertThat(statusOf(others)).isEqualTo(MatchingStatus.PENDING);
        Project reloaded = projectRepository.findById(project.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(ProjectStatus.DEADLINE_PASSED);
        assertThat(reloaded.getClosedAt()).isNull();
    }
}
