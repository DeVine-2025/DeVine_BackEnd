package com.umc.devine.domain.project;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.service.MemberBlockService;
import com.umc.devine.domain.project.dto.matching.MatchingResDTO;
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
import com.umc.devine.domain.project.service.command.MatchingCommandService;
import com.umc.devine.domain.project.service.query.MatchingQueryService;
import com.umc.devine.support.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 지원 현황 목록 4종이 '그 건'의 메시지 원문과 포지션을 내려주는지 검증한다.
 * 같은 건을 PM과 개발자 양쪽에서 열었을 때 값이 일치하는 것이 완료 기준이다.
 */
class MatchingListMessageTest extends IntegrationTestSupport {

    private static final Pageable PAGE = PageRequest.of(0, 10);
    private static final String APPLY_MESSAGE = "결제 도메인 경험을 살려 참여하고 싶습니다.";
    private static final String PROPOSE_MESSAGE = "저희 프로젝트에 프론트엔드로 함께하시면 좋겠습니다.";

    @Autowired private MatchingCommandService matchingCommandService;
    @Autowired private MatchingQueryService matchingQueryService;
    @Autowired private MatchingRepository matchingRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectRequirementMemberRepository requirementMemberRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private MemberBlockService memberBlockService;
    @Autowired private EntityManager entityManager;

    private Member pm;
    private Member developer;
    private Project project;

    @BeforeEach
    void setUp() {
        pm = saveMember("clerk_list_pm", "listpm", MemberMainType.PM, true);
        developer = saveMember("clerk_list_dev", "listdev", MemberMainType.DEVELOPER, true);
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        // 여러 포지션을 모집하는 프로젝트: positions[]만으로는 그 건의 포지션을 알 수 없다
        project = projectRepository.save(Project.builder()
                .name("목록 메시지 테스트").content("소개").status(ProjectStatus.RECRUITING)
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

    private Member saveMember(String clerkId, String nickname, MemberMainType type, boolean disclosure) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(type).disclosure(disclosure).used(MemberStatus.ACTIVE)
                .build());
    }

    // 목록이 영속성 컨텍스트가 아니라 DB에 저장된 값으로 만들어지도록 비운다
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private MatchingResDTO.DeveloperMatchingInfo pmView(MatchingType type) {
        return matchingQueryService.getDevelopers(pm, type, PAGE).developers().getContent().get(0);
    }

    private MatchingResDTO.ProjectMatchingInfo developerView(MatchingType type) {
        return matchingQueryService.getProjects(developer, type, PAGE).projects().getContent().get(0);
    }

    @Test
    @DisplayName("지원 건은 PM과 개발자 양쪽 목록에서 같은 메시지 원문과 포지션을 내려준다")
    void apply_bothSidesSeeSameMessageAndPart() {
        matchingCommandService.applyToProject(developer, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE);
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.APPLY);
        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);

        assertThat(pmSide.matchingId()).isEqualTo(developerSide.matchingId());
        assertThat(pmSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
        assertThat(developerSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
        assertThat(developerSide.content()).isEqualTo(APPLY_MESSAGE);
        assertThat(pmSide.part()).isEqualTo(ProjectPart.BACKEND);
        assertThat(developerSide.part()).isEqualTo(ProjectPart.BACKEND);
        assertThat(developerSide.partName()).isEqualTo(pmSide.partName())
                .isEqualTo(ProjectPart.BACKEND.getDisplayName());
    }

    @Test
    @DisplayName("제안 건은 PM과 개발자 양쪽 목록에서 같은 메시지 원문과 포지션을 내려준다")
    void propose_bothSidesSeeSameMessageAndPart() {
        matchingCommandService.proposeToMember(
                pm, developer.getNickname(), project.getId(), ProjectPart.FRONTEND, PROPOSE_MESSAGE);
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.PROPOSE);
        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.PROPOSE);

        assertThat(pmSide.matchingId()).isEqualTo(developerSide.matchingId());
        assertThat(pmSide.matchingMessage()).isEqualTo(PROPOSE_MESSAGE);
        assertThat(developerSide.matchingMessage()).isEqualTo(PROPOSE_MESSAGE);
        assertThat(developerSide.content()).isEqualTo(PROPOSE_MESSAGE);
        assertThat(pmSide.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(developerSide.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(developerSide.partName()).isEqualTo(pmSide.partName())
                .isEqualTo(ProjectPart.FRONTEND.getDisplayName());
    }

    @Test
    @DisplayName("여러 포지션을 모집해도 positions와 별개로 그 건에서 고른 포지션 하나를 내려준다")
    void developerSide_returnsChosenPartApartFromPositions() {
        matchingCommandService.applyToProject(developer, project.getId(), ProjectPart.FRONTEND, APPLY_MESSAGE);
        flushAndClear();

        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);

        assertThat(developerSide.positions()).extracting(MatchingResDTO.PositionInfo::part)
                .containsExactlyInAnyOrder(ProjectPart.BACKEND, ProjectPart.FRONTEND);
        assertThat(developerSide.part()).isEqualTo(ProjectPart.FRONTEND);
    }

    @Test
    @DisplayName("메시지 필수화 이전에 저장된 기존 지원 내역은 양쪽 모두 matchingMessage가 null이다")
    void legacyApplicationWithoutMessage_returnsNull() {
        matchingRepository.save(Matching.builder()
                .project(project).member(developer).matchingType(MatchingType.APPLY)
                .status(MatchingStatus.PENDING).part(ProjectPart.BACKEND)
                .build());
        flushAndClear();

        assertThat(pmView(MatchingType.APPLY).matchingMessage()).isNull();
        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);
        assertThat(developerSide.matchingMessage()).isNull();
        assertThat(developerSide.content()).isNull();
        assertThat(developerSide.part()).isEqualTo(ProjectPart.BACKEND);
    }

    @Test
    @DisplayName("지원 파트를 바꾸면 양쪽 목록의 포지션이 함께 바뀌고 메시지는 유지된다")
    void updatePart_reflectedOnBothSidesWithMessageKept() {
        matchingCommandService.applyToProject(developer, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE);
        matchingCommandService.updateApplicationPart(developer, project.getId(), ProjectPart.FRONTEND);
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.APPLY);
        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);

        assertThat(pmSide.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(developerSide.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(pmSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
        assertThat(developerSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
    }

    @Test
    @DisplayName("PM 목록: 프로필 비공개 개발자의 지원 건은 프로필만 가리고 파트와 메시지는 내려준다")
    void pmSide_privateProfile_showsPartAndMessage() {
        Member privateDeveloper = saveMember("clerk_list_priv", "listpriv", MemberMainType.DEVELOPER, false);
        matchingCommandService.applyToProject(privateDeveloper, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE);
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.APPLY);

        assertThat(pmSide.canViewDetail()).isFalse();
        assertThat(pmSide.part()).isEqualTo(ProjectPart.BACKEND);
        assertThat(pmSide.partName()).isEqualTo(ProjectPart.BACKEND.getDisplayName());
        assertThat(pmSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
        assertThat(pmSide.developerId()).isNull();
        assertThat(pmSide.body()).isNull();
        assertThat(pmSide.developerImageUrl()).isNull();
        assertThat(pmSide.techStacks()).isEmpty();
        assertThat(pmSide.categories()).isEmpty();
    }

    @Test
    @DisplayName("PM 목록: 프로젝트가 숨김 처리돼도 작성자 본인에게는 비공개 개발자의 파트와 메시지를 내려준다")
    void pmSide_hiddenProject_stillShowsPartAndMessage() {
        // 숨김은 제3자인 개발자에게 프로젝트를 가리는 규칙이다. PM은 작성자 본인이고
        // 숨김 상태에서도 대기 중인 지원을 거절해야 하므로, PM 목록은 숨김 여부를 보지 않는다
        Member privateDeveloper = saveMember("clerk_list_priv", "listpriv", MemberMainType.DEVELOPER, false);
        matchingCommandService.applyToProject(privateDeveloper, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE);
        projectRepository.findById(project.getId()).orElseThrow().changeReportBlind(true, LocalDateTime.now());
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.APPLY);

        assertThat(pmSide.canViewDetail()).isFalse();
        assertThat(pmSide.part()).isEqualTo(ProjectPart.BACKEND);
        assertThat(pmSide.partName()).isEqualTo(ProjectPart.BACKEND.getDisplayName());
        assertThat(pmSide.matchingMessage()).isEqualTo(APPLY_MESSAGE);
    }

    @Test
    @DisplayName("PM 목록: 차단 관계인 건은 파트와 메시지를 내려주지 않는다")
    void pmSide_blocked_hidesPartAndMessage() {
        // 차단하면 대기 중인 매칭은 취소되어 목록에서 빠지므로, 수락된 건으로 검증한다
        Long matchingId = matchingCommandService
                .applyToProject(developer, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE).matchingId();
        matchingCommandService.respondToApplication(pm, matchingId, MatchingDecision.ACCEPT);
        memberBlockService.block(pm, developer.getNickname());
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.APPLY);

        assertThat(pmSide.matchingId()).isEqualTo(matchingId);
        assertThat(pmSide.canViewDetail()).isFalse();
        assertThat(pmSide.part()).isNull();
        assertThat(pmSide.partName()).isNull();
        assertThat(pmSide.matchingMessage()).isNull();
    }

    @Test
    @DisplayName("PM 목록: 프로필 비공개 개발자에게 보낸 제안 건도 파트와 메시지를 내려준다")
    void pmSide_privateProfile_showsProposalPartAndMessage() {
        Member privateDeveloper = saveMember("clerk_list_priv", "listpriv", MemberMainType.DEVELOPER, false);
        matchingCommandService.proposeToMember(
                pm, privateDeveloper.getNickname(), project.getId(), ProjectPart.FRONTEND, PROPOSE_MESSAGE);
        flushAndClear();

        MatchingResDTO.DeveloperMatchingInfo pmSide = pmView(MatchingType.PROPOSE);

        assertThat(pmSide.canViewDetail()).isFalse();
        assertThat(pmSide.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(pmSide.matchingMessage()).isEqualTo(PROPOSE_MESSAGE);
    }

    @Test
    @DisplayName("개발자 목록: 차단 관계인 건은 메시지와 포지션을 내려주지 않는다")
    void developerSide_blocked_hidesMessageAndPart() {
        // 차단하면 대기 중인 매칭은 취소되어 목록에서 빠지므로, 수락된 건으로 검증한다
        Long matchingId = matchingCommandService
                .applyToProject(developer, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE).matchingId();
        matchingCommandService.respondToApplication(pm, matchingId, MatchingDecision.ACCEPT);
        memberBlockService.block(developer, pm.getNickname());
        flushAndClear();

        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);

        assertThat(developerSide.matchingId()).isEqualTo(matchingId);
        assertThat(developerSide.canViewDetail()).isFalse();
        assertThat(developerSide.matchingMessage()).isNull();
        assertThat(developerSide.content()).isNull();
        assertThat(developerSide.part()).isNull();
        assertThat(developerSide.partName()).isNull();
    }

    @Test
    @DisplayName("개발자 목록: 숨김 처리된 프로젝트의 건은 메시지와 포지션을 내려주지 않는다")
    void developerSide_cannotViewDetail_hidesMessageAndPart() {
        matchingCommandService.applyToProject(developer, project.getId(), ProjectPart.BACKEND, APPLY_MESSAGE);
        projectRepository.findById(project.getId()).orElseThrow().changeReportBlind(true, LocalDateTime.now());
        flushAndClear();

        MatchingResDTO.ProjectMatchingInfo developerSide = developerView(MatchingType.APPLY);

        assertThat(developerSide.canViewDetail()).isFalse();
        assertThat(developerSide.matchingMessage()).isNull();
        assertThat(developerSide.content()).isNull();
        assertThat(developerSide.part()).isNull();
        assertThat(developerSide.partName()).isNull();
    }
}
