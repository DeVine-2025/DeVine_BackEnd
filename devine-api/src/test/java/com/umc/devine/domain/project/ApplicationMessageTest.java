package com.umc.devine.domain.project;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.project.dto.matching.MatchingReqDTO;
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
import com.umc.devine.domain.project.service.command.MatchingCommandService;
import com.umc.devine.support.IntegrationTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 지원 메시지가 필수로 저장되고, 파트 변경으로는 바뀌지 않는지 검증한다.
 * 제안 메시지와 같은 컬럼(matching.content)을 쓰므로 DB 변경은 없다.
 */
class ApplicationMessageTest extends IntegrationTestSupport {

    private static final String MESSAGE = "결제 도메인 경험을 살려 백엔드로 참여하고 싶습니다.";

    @Autowired private MatchingCommandService matchingCommandService;
    @Autowired private MatchingRepository matchingRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private ProjectRequirementMemberRepository requirementMemberRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private Validator validator;
    @Autowired private ObjectMapper objectMapper;

    private Member developer;
    private Project project;

    @BeforeEach
    void setUp() {
        Member pm = saveMember("clerk_msg_pm", "msgpm", MemberMainType.PM);
        developer = saveMember("clerk_msg_dev", "msgdev", MemberMainType.DEVELOPER);
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        project = projectRepository.save(Project.builder()
                .name("메시지 테스트").content("소개").status(ProjectStatus.RECRUITING)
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

    // 영속성 컨텍스트를 비우고 DB에 실제로 저장된 값을 읽는다
    private Matching reload(Long matchingId) {
        entityManager.flush();
        entityManager.clear();
        return matchingRepository.findById(matchingId).orElseThrow();
    }

    @Test
    @DisplayName("지원할 때 보낸 메시지는 원문 그대로 저장된다")
    void apply_savesMessage() {
        Long matchingId = matchingCommandService
                .applyToProject(developer, project.getId(), ProjectPart.BACKEND, MESSAGE).matchingId();

        Matching saved = reload(matchingId);
        assertThat(saved.getContent()).isEqualTo(MESSAGE);
        assertThat(saved.getPart()).isEqualTo(ProjectPart.BACKEND);
    }

    @Test
    @DisplayName("앞뒤 공백이 있어도 내용이 있으면 다듬지 않고 저장한다")
    void apply_keepsSurroundingWhitespace() {
        String message = "  줄바꿈이 있는\n메시지  ";

        Long matchingId = matchingCommandService
                .applyToProject(developer, project.getId(), ProjectPart.BACKEND, message).matchingId();

        assertThat(reload(matchingId).getContent()).isEqualTo(message);
    }

    @Test
    @DisplayName("지원 파트를 바꿔도 저장된 메시지는 유지된다")
    void updatePart_keepsMessage() {
        Long matchingId = matchingCommandService
                .applyToProject(developer, project.getId(), ProjectPart.BACKEND, MESSAGE).matchingId();

        matchingCommandService.updateApplicationPart(developer, project.getId(), ProjectPart.FRONTEND);

        Matching updated = reload(matchingId);
        assertThat(updated.getPart()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(updated.getContent()).isEqualTo(MESSAGE);
    }

    @Test
    @DisplayName("지원 메시지는 500자까지 허용하고 501자부터 거부한다")
    void applyReqDto_limitsMessageLength() {
        assertThat(validator.validate(new MatchingReqDTO.ApplyReqDTO(ProjectPart.BACKEND, "가".repeat(500))))
                .isEmpty();
        assertThat(validator.validate(new MatchingReqDTO.ApplyReqDTO(ProjectPart.BACKEND, "가".repeat(501))))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("content");
    }

    @Test
    @DisplayName("제안 내용도 500자까지 허용하고 501자부터 거부한다")
    void proposeReqDto_limitsMessageLength() {
        assertThat(validator.validate(new MatchingReqDTO.ProposeReqDTO(1L, ProjectPart.BACKEND, "가".repeat(500))))
                .isEmpty();
        assertThat(validator.validate(new MatchingReqDTO.ProposeReqDTO(1L, ProjectPart.BACKEND, "가".repeat(501))))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("content");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " \n\t "})
    @DisplayName("지원 메시지는 필수라 없거나 공백뿐이면 거부한다")
    void applyReqDto_requiresMessage(String content) {
        assertThat(validator.validate(new MatchingReqDTO.ApplyReqDTO(ProjectPart.BACKEND, content)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("content");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " \n\t "})
    @DisplayName("제안 내용도 필수라 없거나 공백뿐이면 거부한다")
    void proposeReqDto_requiresMessage(String content) {
        assertThat(validator.validate(new MatchingReqDTO.ProposeReqDTO(1L, ProjectPart.BACKEND, content)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("content");
    }

    @Test
    @DisplayName("파트 수정 요청은 메시지 필드가 없어, 지원 폼 본문을 그대로 보내도 길이 검증에 걸리지 않는다")
    void updatePartReqDto_ignoresContent() throws Exception {
        String body = objectMapper.writeValueAsString(
                new MatchingReqDTO.ApplyReqDTO(ProjectPart.FRONTEND, "가".repeat(501)));

        MatchingReqDTO.UpdateApplicationPartReqDTO dto =
                objectMapper.readValue(body, MatchingReqDTO.UpdateApplicationPartReqDTO.class);

        assertThat(dto.part()).isEqualTo(ProjectPart.FRONTEND);
        assertThat(validator.validate(dto)).isEmpty();
    }
}
