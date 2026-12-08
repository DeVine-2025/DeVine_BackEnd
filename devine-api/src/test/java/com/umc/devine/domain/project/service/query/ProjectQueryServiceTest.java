package com.umc.devine.domain.project.service.query;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.service.MemberBlockService;
import com.umc.devine.domain.project.dto.ProjectReqDTO;
import com.umc.devine.domain.project.dto.ProjectResDTO;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.entity.ProjectEmbedding;
import com.umc.devine.domain.project.entity.ProjectRequirementMember;
import com.umc.devine.domain.project.enums.*;
import com.umc.devine.domain.project.exception.ProjectException;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.domain.project.repository.ProjectRequirementMemberRepository;
import com.umc.devine.domain.report.entity.DevReport;
import com.umc.devine.domain.report.entity.ReportEmbedding;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechName;
import com.umc.devine.domain.techstack.enums.TechstackSource;
import com.umc.devine.domain.techstack.repository.TechstackRepository;
import com.umc.devine.global.enums.EmbeddingStatus;
import com.umc.devine.global.dto.PagedResponse;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import jakarta.persistence.EntityManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class ProjectQueryServiceTest extends IntegrationTestSupport {

    @Autowired
    private ProjectQueryService projectQueryService;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProjectRequirementMemberRepository requirementMemberRepository;

    @Autowired
    private MemberBlockService memberBlockService;

    @Autowired
    private TechstackRepository techstackRepository;

    @Autowired
    private EntityManager entityManager;

    private Member pmMember;
    private Category ecommerceCategory;
    private Category healthcareCategory;

    @BeforeEach
    void setUp() {
        pmMember = memberRepository.save(Member.builder()
                .clerkId("clerk_pm_query")
                .name("PM쿼리")
                .nickname("pmquery")
                .mainType(MemberMainType.PM)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());

        ecommerceCategory = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();

        healthcareCategory = categoryRepository.findByGenre(CategoryGenre.HEALTHCARE).orElseThrow();
    }

    private Project createProject(String name, ProjectField field, Category category, ProjectStatus status) {
        return projectRepository.save(Project.builder()
                .name(name)
                .content(name + " 내용")
                .status(status)
                .projectField(field)
                .mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE)
                .location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(30))
                .category(category)
                .member(pmMember)
                .build());
    }

    private Project createProject(String name, ProjectStatus status, LocalDate recruitmentDeadline) {
        return projectRepository.save(Project.builder()
                .name(name)
                .content(name + " 내용")
                .status(status)
                .projectField(ProjectField.WEB)
                .mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE)
                .location("온라인")
                .recruitmentDeadline(recruitmentDeadline)
                .category(ecommerceCategory)
                .member(pmMember)
                .build());
    }

    private Project createProjectWithSummary(String name, String summary) {
        return projectRepository.save(Project.builder()
                .name(name)
                .summary(summary)
                .content(name + " 내용")
                .status(ProjectStatus.RECRUITING)
                .projectField(ProjectField.WEB)
                .mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE)
                .location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(30))
                .category(ecommerceCategory)
                .member(pmMember)
                .build());
    }

    // created_at은 감사(auditing)로 채워지고 수정이 막혀 있어, 등록 시각을 지정하려면 직접 갱신해야 한다
    private void setCreatedAt(Project project, LocalDateTime createdAt) {
        entityManager.flush();
        entityManager.createNativeQuery("UPDATE project SET created_at = :createdAt WHERE project_id = :id")
                .setParameter("createdAt", createdAt)
                .setParameter("id", project.getId())
                .executeUpdate();
        entityManager.clear();
    }

    private ProjectReqDTO.SearchProjectReq search(List<ProjectStatus> statuses, int page, int size) {
        return ProjectReqDTO.SearchProjectReq.builder()
                .statuses(statuses)
                .page(page)
                .size(size)
                .build();
    }

    private List<String> titles(ProjectResDTO.SearchProjectsRes result) {
        return result.projects().getContent().stream()
                .map(ProjectResDTO.ProjectSummary::title)
                .toList();
    }

    private Project createHiddenProject(String name, ProjectStatus status) {
        Project project = createProject(name, ProjectField.WEB, ecommerceCategory, status);
        project.changeVisibilityByOwner(true, pmMember, java.time.LocalDateTime.now());
        return projectRepository.save(project);
    }

    @Nested
    @DisplayName("프로젝트 상세 조회")
    class GetProjectDetailTest {

        @Test
        @DisplayName("프로젝트 상세 조회에 성공한다")
        void getProjectDetail_success() {
            // given
            Project project = createProject("상세조회 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.RECRUITING);

            // when
            ProjectResDTO.UpdateProjectRes result = projectQueryService.getProjectDetail(null, project.getId());

            // then
            assertThat(result.projectId()).isEqualTo(project.getId());
            assertThat(result.title()).isEqualTo("상세조회 프로젝트");
            assertThat(result.projectField()).isEqualTo(ProjectField.WEB);
            assertThat(result.category()).isEqualTo(CategoryGenre.ECOMMERCE);
            assertThat(result.creatorNickname()).isEqualTo("pmquery");
            assertThat(result.visible()).isTrue();
        }

        @Test
        @DisplayName("삭제된 프로젝트 조회 시 예외가 발생한다")
        void getProjectDetail_deletedProject() {
            // given
            Project project = createProject("삭제 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.DELETED);

            // when & then
            assertThatThrownBy(() -> projectQueryService.getProjectDetail(null, project.getId()))
                    .isInstanceOf(ProjectException.class);
        }

        @Test
        @DisplayName("존재하지 않는 프로젝트 조회 시 예외가 발생한다")
        void getProjectDetail_notFound() {
            // when & then
            assertThatThrownBy(() -> projectQueryService.getProjectDetail(null, 999999L))
                    .isInstanceOf(ProjectException.class);
        }

        @Test
        @DisplayName("비노출 프로젝트는 작성자 본인에게는 조회된다")
        void getProjectDetail_hiddenProject_owner() {
            // given
            Project project = createHiddenProject("비노출 프로젝트", ProjectStatus.RECRUITING);

            // when
            ProjectResDTO.UpdateProjectRes result = projectQueryService.getProjectDetail(pmMember, project.getId());

            // then
            assertThat(result.projectId()).isEqualTo(project.getId());
            assertThat(result.visible()).isFalse();
        }

        @Test
        @DisplayName("비노출 프로젝트는 다른 회원에게는 조회되지 않는다")
        void getProjectDetail_hiddenProject_otherMember() {
            // given
            Project project = createHiddenProject("비노출 프로젝트", ProjectStatus.RECRUITING);
            Member other = memberRepository.save(Member.builder()
                    .clerkId("clerk_other_viewer")
                    .name("다른회원")
                    .nickname("otherviewer")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());

            // when & then
            assertThatThrownBy(() -> projectQueryService.getProjectDetail(other, project.getId()))
                    .isInstanceOf(ProjectException.class);
        }

        @Test
        @DisplayName("비노출 프로젝트는 비로그인 조회 시 조회되지 않는다")
        void getProjectDetail_hiddenProject_anonymous() {
            // given
            Project project = createHiddenProject("비노출 프로젝트", ProjectStatus.RECRUITING);

            // when & then
            assertThatThrownBy(() -> projectQueryService.getProjectDetail(null, project.getId()))
                    .isInstanceOf(ProjectException.class);
        }
    }

    @Nested
    @DisplayName("프로젝트 검색")
    class SearchProjectsTest {

        @BeforeEach
        void setUp() {
            createProject("웹 프로젝트 1", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("웹 프로젝트 2", ProjectField.WEB,
                    healthcareCategory, ProjectStatus.RECRUITING);
            createProject("모바일 프로젝트", ProjectField.MOBILE,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("삭제된 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.DELETED);
            createProject("진행 중 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.IN_PROGRESS);
            createProject("완료된 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.COMPLETED);
        }

        @Test
        @DisplayName("필터 없이 모집 중·진행 중·완료 프로젝트를 반환한다")
        void searchProjects_noFilter() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .page(1)
                    .size(10)
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getContent()).hasSize(5);
        }

        @Test
        @DisplayName("프로젝트 분야로 필터링한다")
        void searchProjects_byField() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .projectFields(List.of(ProjectField.WEB))
                    .page(1)
                    .size(10)
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getContent()).hasSize(4);
            assertThat(result.projects().getContent())
                    .allMatch(p -> p.projectField() == ProjectField.WEB);
        }

        @Test
        @DisplayName("카테고리로 필터링한다")
        void searchProjects_byCategory() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .categories(List.of(CategoryGenre.ECOMMERCE))
                    .page(1)
                    .size(10)
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getContent()).hasSize(4);
            assertThat(result.projects().getContent())
                    .allMatch(p -> p.category() == CategoryGenre.ECOMMERCE);
        }

        @Test
        @DisplayName("복수 필터를 동시에 적용한다")
        void searchProjects_multipleFilters() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .projectFields(List.of(ProjectField.WEB))
                    .categories(List.of(CategoryGenre.ECOMMERCE))
                    .page(1)
                    .size(10)
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getContent()).hasSize(3);
            assertThat(result.projects().getContent())
                    .allMatch(p -> p.projectField() == ProjectField.WEB && p.category() == CategoryGenre.ECOMMERCE);
        }

        @Test
        @DisplayName("페이지네이션이 올바르게 동작한다")
        void searchProjects_pagination() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .page(1)
                    .size(2)
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getContent()).hasSize(2);
            assertThat(result.projects().getTotalElements()).isEqualTo(5);
        }

        @Test
        @DisplayName("마감일 지남·마감·삭제·숨김 프로젝트는 검색 결과에 포함되지 않는다")
        void searchProjects_excludeNonListable() {
            // given
            createProject("마감일 지난 프로젝트", ProjectField.WEB, ecommerceCategory, ProjectStatus.DEADLINE_PASSED);
            createProject("마감된 프로젝트", ProjectField.WEB, ecommerceCategory, ProjectStatus.CLOSED);
            createHiddenProject("숨긴 모집 중 프로젝트", ProjectStatus.RECRUITING);
            createHiddenProject("숨긴 진행 중 프로젝트", ProjectStatus.IN_PROGRESS);
            createHiddenProject("숨긴 완료 프로젝트", ProjectStatus.COMPLETED);

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(result.projects().getTotalElements()).isEqualTo(5);
            assertThat(result.projects().getContent())
                    .extracting(ProjectResDTO.ProjectSummary::status)
                    .containsOnly(ProjectStatus.RECRUITING, ProjectStatus.IN_PROGRESS, ProjectStatus.COMPLETED);
            assertThat(titles(result))
                    .doesNotContain("삭제된 프로젝트", "마감일 지난 프로젝트", "마감된 프로젝트",
                            "숨긴 모집 중 프로젝트", "숨긴 진행 중 프로젝트", "숨긴 완료 프로젝트");
        }

        @Test
        @DisplayName("모집 중은 마감일이 지나면 빠지지만 진행 중·완료는 마감일이 지나도 나온다")
        void searchProjects_deadlineAppliesOnlyToRecruiting() {
            // given
            LocalDate yesterday = LocalDate.now().minusDays(1);
            createProject("마감일 지난 모집 중", ProjectStatus.RECRUITING, yesterday);
            createProject("마감일 지난 진행 중", ProjectStatus.IN_PROGRESS, yesterday);
            createProject("마감일 지난 완료", ProjectStatus.COMPLETED, yesterday);

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(titles(result))
                    .contains("마감일 지난 진행 중", "마감일 지난 완료")
                    .doesNotContain("마감일 지난 모집 중");
        }

        @Test
        @DisplayName("모집 마감일이 오늘인 모집 중 프로젝트는 나온다")
        void searchProjects_recruitingDeadlineToday() {
            // given
            createProject("오늘 마감 모집 중", ProjectStatus.RECRUITING, LocalDate.now());

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(titles(result)).contains("오늘 마감 모집 중");
        }

        @Test
        @DisplayName("statuses로 모집 중만 골라도 마감일이 지난 모집 중은 빠진다")
        void searchProjects_recruitingStatusStillAppliesDeadline() {
            // given
            createProject("마감일 지난 모집 중", ProjectStatus.RECRUITING, LocalDate.now().minusDays(1));

            // when
            ProjectResDTO.SearchProjectsRes onlyRecruiting = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.RECRUITING), 1, 20));
            ProjectResDTO.SearchProjectsRes withInProgress = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.RECRUITING, ProjectStatus.IN_PROGRESS), 1, 20));

            // then
            assertThat(onlyRecruiting.projects().getTotalElements()).isEqualTo(3);
            assertThat(titles(onlyRecruiting)).doesNotContain("마감일 지난 모집 중");
            assertThat(withInProgress.projects().getTotalElements()).isEqualTo(4);
            assertThat(titles(withInProgress)).doesNotContain("마감일 지난 모집 중");
        }

        @Test
        @DisplayName("관리자 비노출·신고 블라인드된 진행 중·완료 프로젝트도 나오지 않는다")
        void searchProjects_excludeAdminHiddenAndReportBlinded() {
            // given
            Project adminHidden = createProject("관리자 비노출 진행 중", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.IN_PROGRESS);
            adminHidden.changeVisibilityByAdmin(false, pmMember, LocalDateTime.now());
            Project blinded = createProject("신고 블라인드 완료", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.COMPLETED);
            blinded.changeReportBlind(true, LocalDateTime.now());

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(result.projects().getTotalElements()).isEqualTo(5);
            assertThat(titles(result)).doesNotContain("관리자 비노출 진행 중", "신고 블라인드 완료");
        }

        @Test
        @DisplayName("차단 관계인 작성자의 진행 중·완료 프로젝트는 건수에서도 빠진다")
        void searchProjects_excludeBlockedOwnerInAllStatuses() {
            // given
            Member viewer = memberRepository.save(Member.builder()
                    .clerkId("clerk_viewer_query")
                    .name("조회자")
                    .nickname("viewerquery")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());
            memberBlockService.block(viewer, pmMember.getNickname());

            // when
            ProjectResDTO.SearchProjectsRes blockedView = projectQueryService.searchProjects(viewer, search(null, 1, 20));
            ProjectResDTO.SearchProjectsRes blockedViewByStatus = projectQueryService.searchProjects(viewer,
                    search(List.of(ProjectStatus.IN_PROGRESS, ProjectStatus.COMPLETED), 1, 20));
            ProjectResDTO.SearchProjectsRes anonymousView = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(blockedView.projects().getTotalElements()).isZero();
            assertThat(blockedViewByStatus.projects().getTotalElements()).isZero();
            assertThat(anonymousView.projects().getTotalElements()).isEqualTo(5);
        }

        @Test
        @DisplayName("statuses로 좁힌 건수 기준으로 전체 건수와 페이지 수를 계산한다")
        void searchProjects_totalsFollowStatuses() {
            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.RECRUITING), 1, 2));

            // then
            assertThat(result.projects().getContent()).hasSize(2);
            assertThat(result.projects().getTotalElements()).isEqualTo(3);
            assertThat(result.projects().getTotalPages()).isEqualTo(2);
        }

        @Test
        @DisplayName("statuses로 상태를 좁힌다")
        void searchProjects_byStatuses() {
            // when
            ProjectResDTO.SearchProjectsRes inProgress = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.IN_PROGRESS), 1, 20));
            ProjectResDTO.SearchProjectsRes finishedOrRunning = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.COMPLETED, ProjectStatus.IN_PROGRESS), 1, 20));
            ProjectResDTO.SearchProjectsRes recruiting = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.RECRUITING), 1, 20));

            // then
            assertThat(titles(inProgress)).containsExactly("진행 중 프로젝트");
            assertThat(titles(finishedOrRunning)).containsExactly("진행 중 프로젝트", "완료된 프로젝트");
            assertThat(recruiting.projects().getTotalElements()).isEqualTo(3);
            assertThat(recruiting.projects().getContent()).allMatch(p -> p.status() == ProjectStatus.RECRUITING);
        }

        @Test
        @DisplayName("statuses가 비어 있으면 세 상태 전부를 반환한다")
        void searchProjects_emptyStatuses() {
            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(List.of(), 1, 20));

            // then
            assertThat(result.projects().getTotalElements()).isEqualTo(5);
        }

        @Test
        @DisplayName("statuses 필터와 다른 필터를 함께 적용한다")
        void searchProjects_statusesWithOtherFilters() {
            // given
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder()
                    .projectFields(List.of(ProjectField.MOBILE))
                    .statuses(List.of(ProjectStatus.IN_PROGRESS, ProjectStatus.COMPLETED))
                    .build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(result.projects().getTotalElements()).isZero();
        }
    }

    @Nested
    @DisplayName("프로젝트 검색 기본 정렬")
    class SearchProjectsOrderTest {

        // 등록 순서를 상태 순서와 반대로 둬서, 최신순만으로는 통과할 수 없게 한다
        @BeforeEach
        void setUp() {
            createProject("모집 1", ProjectField.WEB, ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("진행 1", ProjectField.WEB, ecommerceCategory, ProjectStatus.IN_PROGRESS);
            createProject("완료 1", ProjectField.WEB, ecommerceCategory, ProjectStatus.COMPLETED);
            createProject("모집 2", ProjectField.WEB, ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("진행 2", ProjectField.WEB, ecommerceCategory, ProjectStatus.IN_PROGRESS);
            createProject("완료 2", ProjectField.WEB, ecommerceCategory, ProjectStatus.COMPLETED);
        }

        @Test
        @DisplayName("모집 중 → 진행 중 → 완료 순이고 같은 상태 안에서는 최신순이다")
        void searchProjects_orderedByStatusThenNewest() {
            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(titles(result))
                    .containsExactly("모집 2", "모집 1", "진행 2", "진행 1", "완료 2", "완료 1");
        }

        @Test
        @DisplayName("페이지를 나눠도 순서가 이어지고 겹치거나 빠지지 않는다")
        void searchProjects_orderKeptAcrossPages() {
            // when
            ProjectResDTO.SearchProjectsRes first = projectQueryService.searchProjects(null, search(null, 1, 4));
            ProjectResDTO.SearchProjectsRes second = projectQueryService.searchProjects(null, search(null, 2, 4));

            // then
            assertThat(first.projects().getTotalElements()).isEqualTo(6);
            assertThat(titles(first)).containsExactly("모집 2", "모집 1", "진행 2", "진행 1");
            assertThat(titles(second)).containsExactly("완료 2", "완료 1");
        }

        @Test
        @DisplayName("같은 상태 안의 순서는 id가 아니라 등록 시각을 따른다")
        void searchProjects_newestByCreatedAtNotId() {
            // given: 먼저 만든(id가 작은) 프로젝트의 등록 시각을 가장 최근으로 바꾼다
            Project oldestId = projectRepository.findAll().stream()
                    .filter(p -> p.getName().equals("모집 1")).findFirst().orElseThrow();
            setCreatedAt(oldestId, LocalDateTime.now().plusDays(1));

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, search(null, 1, 20));

            // then
            assertThat(titles(result))
                    .containsExactly("모집 1", "모집 2", "진행 2", "진행 1", "완료 2", "완료 1");
        }

        @Test
        @DisplayName("등록 시각이 같으면 id가 큰 순으로 고정돼 한 건씩 넘겨도 겹치거나 빠지지 않는다")
        void searchProjects_sameCreatedAtOrderedById() {
            // given
            LocalDateTime sameTime = LocalDateTime.now().minusDays(1).withNano(0);
            List<Project> all = projectRepository.findAll().stream()
                    .filter(p -> p.getMember().getId().equals(pmMember.getId())).toList();
            all.forEach(project -> setCreatedAt(project, sameTime));

            // when
            List<String> paged = new java.util.ArrayList<>();
            for (int page = 1; page <= 6; page++) {
                paged.addAll(titles(projectQueryService.searchProjects(null, search(null, page, 1))));
            }

            // then
            assertThat(paged).containsExactly("모집 2", "모집 1", "진행 2", "진행 1", "완료 2", "완료 1");
        }

        @Test
        @DisplayName("statuses로 좁혀도 상태 순서를 유지한다")
        void searchProjects_orderKeptWithStatuses() {
            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null,
                    search(List.of(ProjectStatus.COMPLETED, ProjectStatus.RECRUITING), 1, 20));

            // then
            assertThat(titles(result)).containsExactly("모집 2", "모집 1", "완료 2", "완료 1");
        }
    }

    @Nested
    @DisplayName("주간 베스트 프로젝트")
    class WeeklyBestProjectsTest {

        @Test
        @DisplayName("주간 베스트 프로젝트를 최대 4개 반환한다")
        void getWeeklyBestProjects_success() {
            // given
            for (int i = 0; i < 5; i++) {
                createProject("프로젝트 " + i, ProjectField.WEB,
                        ecommerceCategory, ProjectStatus.RECRUITING);
            }

            // when
            ProjectResDTO.WeeklyBestProjectsRes result = projectQueryService.getWeeklyBestProjects(null);

            // then
            assertThat(result.projects()).hasSizeLessThanOrEqualTo(4);
        }

        @Test
        @DisplayName("삭제된 프로젝트는 주간 베스트에 포함되지 않는다")
        void getWeeklyBestProjects_excludeDeleted() {
            // given
            createProject("정상 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("삭제된 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.DELETED);

            // when
            ProjectResDTO.WeeklyBestProjectsRes result = projectQueryService.getWeeklyBestProjects(null);

            // then
            assertThat(result.projects()).hasSize(1);
        }
    }

    @Nested
    @DisplayName("내 프로젝트 조회")
    class MyProjectsTest {

        @Test
        @DisplayName("PM의 모집 중 프로젝트를 조회한다")
        void getMyProjects_pmRecruiting() {
            // given
            createProject("모집 중 1", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("모집 중 2", ProjectField.MOBILE,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            createProject("진행 중", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.IN_PROGRESS);

            // when
            ProjectResDTO.MyProjectsRes result = projectQueryService.getMyProjects(
                    pmMember, List.of(ProjectStatus.RECRUITING), PageRequest.of(0, 10));

            // then
            assertThat(result.projects().getContent()).hasSize(2);
        }

        @Test
        @DisplayName("프로젝트가 없으면 빈 결과를 반환한다")
        void getMyProjects_empty() {
            // when
            ProjectResDTO.MyProjectsRes result = projectQueryService.getMyProjects(
                    pmMember, List.of(ProjectStatus.RECRUITING), PageRequest.of(0, 10));

            // then
            assertThat(result.projects().getContent()).isEmpty();
        }

        @Test
        @DisplayName("비노출 프로젝트도 작성자의 내 프로젝트 목록에는 visible=false로 표시된다")
        void getMyProjects_includesHidden() {
            // given
            createProject("노출 프로젝트", ProjectField.WEB, ecommerceCategory, ProjectStatus.RECRUITING);
            createHiddenProject("비노출 프로젝트", ProjectStatus.RECRUITING);

            // when
            ProjectResDTO.MyProjectsRes result = projectQueryService.getMyProjects(
                    pmMember, List.of(ProjectStatus.RECRUITING), PageRequest.of(0, 10));

            // then
            assertThat(result.projects().getContent()).hasSize(2);
            assertThat(result.projects().getContent())
                    .filteredOn(info -> info.title().equals("비노출 프로젝트"))
                    .singleElement()
                    .satisfies(info -> assertThat(info.visible()).isFalse());
        }

        @Test
        @DisplayName("개발자 추천 필터용 목록에서는 비노출 프로젝트가 제외된다")
        void getMyCreatedRecruitingProjects_excludesHidden() {
            // given: 확인용 목록과 달리 액션 대상을 고르는 목록이라 제재로 숨겨진 글은 빠져야 한다
            createProject("노출 프로젝트", ProjectField.WEB, ecommerceCategory, ProjectStatus.RECRUITING);
            createHiddenProject("비노출 프로젝트", ProjectStatus.RECRUITING);

            // when
            ProjectResDTO.MyProjectsRes result =
                    projectQueryService.getMyCreatedRecruitingProjects(pmMember, PageRequest.of(0, 10));

            // then
            assertThat(result.projects().getContent()).hasSize(1);
            assertThat(result.projects().getContent().get(0).title()).isEqualTo("노출 프로젝트");
        }
    }

    @Nested
    @DisplayName("프로젝트 한 줄 소개 조회")
    class ProjectSummaryTest {

        private static final String SUMMARY = "딱 맞는 개발자를 찾아주는 매칭 서비스";

        private ProjectResDTO.ProjectSummary findById(List<ProjectResDTO.ProjectSummary> projects, Long projectId) {
            return projects.stream()
                    .filter(p -> p.projectId().equals(projectId))
                    .findFirst()
                    .orElseThrow();
        }

        // 벡터 추천 대상이 되도록 개발자 리포트 임베딩과 프로젝트 임베딩을 같은 벡터로 만든다
        private Member createDeveloperMatchedTo(Project project) {
            Member developer = memberRepository.save(Member.builder()
                    .clerkId("clerk_dev_summary")
                    .name("추천개발자")
                    .nickname("devsummary")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());

            float[] vector = new float[1536];
            vector[0] = 1;

            GitRepoUrl repo = GitRepoUrl.builder()
                    .member(developer)
                    .gitUrl("https://github.com/example/summary")
                    .build();
            entityManager.persist(repo);
            DevReport report = DevReport.builder()
                    .gitRepoUrl(repo)
                    .reportType(ReportType.MAIN)
                    .content("{}")
                    .build();
            entityManager.persist(report);
            entityManager.persist(ReportEmbedding.builder()
                    .devReport(report)
                    .embedding(vector)
                    .status(EmbeddingStatus.SUCCESS)
                    .build());
            entityManager.persist(ProjectEmbedding.builder()
                    .project(project)
                    .embedding(vector)
                    .status(EmbeddingStatus.SUCCESS)
                    .build());
            entityManager.persist(ProjectRequirementMember.builder()
                    .project(project)
                    .part(ProjectPart.BACKEND)
                    .requirementNum(1)
                    .build());
            entityManager.persist(DevTechstack.builder()
                    .member(developer)
                    .techstack(techstackRepository.findByName(TechName.BACKEND).orElseThrow())
                    .source(TechstackSource.MANUAL)
                    .build());
            entityManager.flush();
            entityManager.clear();
            return developer;
        }

        @Test
        @DisplayName("상세 조회에 한 줄 소개가 포함된다")
        void getProjectDetail_returnsSummary() {
            // given
            Project project = createProjectWithSummary("소개 있는 프로젝트", SUMMARY);

            // when
            ProjectResDTO.UpdateProjectRes result = projectQueryService.getProjectDetail(null, project.getId());

            // then
            assertThat(result.summary()).isEqualTo(SUMMARY);
        }

        @Test
        @DisplayName("한 줄 소개가 없는 기존 프로젝트는 상세와 목록에서 null을 반환한다")
        void legacyProject_returnsNullSummary() {
            // given
            Project project = createProject("기존 프로젝트", ProjectField.WEB,
                    ecommerceCategory, ProjectStatus.RECRUITING);
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder().build();

            // when
            ProjectResDTO.UpdateProjectRes detail = projectQueryService.getProjectDetail(null, project.getId());
            ProjectResDTO.SearchProjectsRes search = projectQueryService.searchProjects(null, request);

            // then
            assertThat(detail.summary()).isNull();
            assertThat(findById(search.projects().getContent(), project.getId()).summary()).isNull();
        }

        @Test
        @DisplayName("탐색 목록에 한 줄 소개가 포함된다")
        void searchProjects_returnsSummary() {
            // given
            Project project = createProjectWithSummary("소개 있는 프로젝트", SUMMARY);
            ProjectReqDTO.SearchProjectReq request = ProjectReqDTO.SearchProjectReq.builder().build();

            // when
            ProjectResDTO.SearchProjectsRes result = projectQueryService.searchProjects(null, request);

            // then
            assertThat(findById(result.projects().getContent(), project.getId()).summary()).isEqualTo(SUMMARY);
        }

        @Test
        @DisplayName("주간 베스트 목록에 한 줄 소개가 포함된다")
        void getWeeklyBestProjects_returnsSummary() {
            // given
            Project project = createProjectWithSummary("소개 있는 프로젝트", SUMMARY);

            // when
            ProjectResDTO.WeeklyBestProjectsRes result = projectQueryService.getWeeklyBestProjects(null);

            // then
            assertThat(findById(result.projects(), project.getId()).summary()).isEqualTo(SUMMARY);
        }

        @Test
        @DisplayName("추천 목록과 추천 미리보기에 한 줄 소개가 포함된다")
        void recommendedProjects_returnSummary() {
            // given
            Project project = createProjectWithSummary("소개 있는 프로젝트", SUMMARY);
            Member developer = createDeveloperMatchedTo(project);

            // when
            ProjectResDTO.RecommendedProjectsRes recommended = projectQueryService.getRecommendedProjects(
                    developer, ProjectReqDTO.RecommendProjectsReq.builder().build());
            ProjectResDTO.RecommendedProjectsRes preview = projectQueryService.getRecommendedProjectsPreview(
                    developer, ProjectReqDTO.RecommendProjectsPreviewReq.builder().limit(6).build());

            // then
            assertThat(recommended.projects())
                    .extracting(ProjectResDTO.RecommendedProjectSummary::projectId, ProjectResDTO.RecommendedProjectSummary::summary)
                    .containsExactly(tuple(project.getId(), SUMMARY));
            assertThat(preview.projects())
                    .extracting(ProjectResDTO.RecommendedProjectSummary::projectId, ProjectResDTO.RecommendedProjectSummary::summary)
                    .containsExactly(tuple(project.getId(), SUMMARY));
        }
    }

    @Nested
    @DisplayName("추천 프로젝트 미리보기")
    class RecommendedProjectsPreviewTest {

        @Test
        @DisplayName("임베딩이 없는 회원은 빈 결과를 반환한다")
        void getRecommendedProjectsPreview_noEmbedding() {
            // given
            Member devMember = memberRepository.save(Member.builder()
                    .clerkId("clerk_dev_recommend")
                    .name("추천개발자")
                    .nickname("devrecommend")
                    .mainType(MemberMainType.DEVELOPER)
                    .disclosure(true)
                    .used(MemberStatus.ACTIVE)
                    .build());

            ProjectReqDTO.RecommendProjectsPreviewReq request =
                    ProjectReqDTO.RecommendProjectsPreviewReq.builder().limit(6).build();

            // when
            ProjectResDTO.RecommendedProjectsRes result =
                    projectQueryService.getRecommendedProjectsPreview(devMember, request);

            // then
            assertThat(result.projects()).isEmpty();
            assertThat(result.count()).isEqualTo(0);
        }
    }
}
