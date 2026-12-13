package com.umc.devine.domain.complaint;

import com.umc.devine.domain.chat.entity.ChatMessage;
import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.repository.ChatMessageRepository;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.complaint.dto.ComplaintReqDTO;
import com.umc.devine.domain.complaint.enums.ComplaintReasonCode;
import com.umc.devine.domain.complaint.enums.ComplaintTargetType;
import com.umc.devine.domain.complaint.exception.ComplaintException;
import com.umc.devine.domain.complaint.exception.code.ComplaintErrorReason;
import com.umc.devine.domain.complaint.repository.ComplaintRepository;
import com.umc.devine.domain.complaint.service.command.ComplaintCommandService;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;

/**
 * 같은 신고자의 신고는 신고자 행 락으로 직렬화된다. 락이 없으면 동시에 들어온 두 요청이 모두 중복 검사와 일일 한도 검사를 통과할 수 있다.
 * 두 요청이 실제로 겹치도록 테스트 트랜잭션 없이 커밋된 데이터로 확인한다.
 * 먼저 검사를 마친 요청은 다른 요청이 같은 검사까지 마치거나(직렬화 없음) 이 요청이 쥔 락에서 대기할 때까지(직렬화 있음) 저장을 미룬다.
 * 직렬화가 없으면 두 요청이 모두 저장 전 상태를 본 채 저장하고, 있으면 늦은 요청은 앞선 요청이 커밋된 뒤에 검사한다.
 * 검사 자체는 실제 저장소 쿼리로 한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ComplaintCreateConcurrencyTest extends IntegrationTestSupport {

    @Autowired private ComplaintCommandService complaintCommandService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoSpyBean private ComplaintRepository complaintRepository;

    private Member complainant;
    private Member respondent;
    private ChatRoom room;
    private ChatMessage message;
    private Project project;

    @BeforeEach
    void setUp() {
        complainant = saveMember("clerk_complaint_race_c", "complaintracec");
        respondent = saveMember("clerk_complaint_race_r", "complaintracer");
        room = chatRoomRepository.save(ChatRoom.builder()
                .member1(complainant)
                .member2(respondent)
                .build());
        message = chatMessageRepository.save(ChatMessage.builder()
                .chatRoom(room)
                .sender(respondent)
                .content("욕설 메시지")
                .build());
        project = projectRepository.save(Project.builder()
                .name("경합 신고 프로젝트").content("소개").status(ProjectStatus.RECRUITING)
                .projectField(ProjectField.WEB).mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(10))
                .category(categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow())
                .member(respondent)
                .build());
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM notification WHERE receiver_id IN (?, ?)", complainant.getId(), respondent.getId());
        jdbcTemplate.update("DELETE FROM complaint WHERE complainant_member_id = ?", complainant.getId());
        jdbcTemplate.update("DELETE FROM project WHERE project_id = ?", project.getId());
        jdbcTemplate.update("DELETE FROM chat_message WHERE chat_room_id = ?", room.getId());
        jdbcTemplate.update("DELETE FROM chat_room WHERE chat_room_id = ?", room.getId());
        jdbcTemplate.update("DELETE FROM member WHERE member_id IN (?, ?)", complainant.getId(), respondent.getId());
    }

    @Test
    @DisplayName("같은 채팅 메시지를 동시에 두 번 신고하면 한 건만 저장되고 나머지는 409(DUPLICATE_TARGET)로 거부된다")
    void createChat_concurrently_onlyOneSavedAndOtherIsDuplicate() throws Exception {
        AtomicBoolean overlapped = overlapAtTargetDuplicateCheck();

        List<Throwable> failures = runConcurrently(
                () -> report(ComplaintTargetType.CHAT, message.getId()),
                () -> report(ComplaintTargetType.CHAT, message.getId()));

        assertOnlyOneSaved(overlapped, failures, ComplaintErrorReason.DUPLICATE_TARGET, 1);
    }

    @Test
    @DisplayName("같은 프로젝트를 동시에 두 번 신고하면 한 건만 저장되고 나머지는 409(DUPLICATE_TARGET)로 거부된다")
    void createProject_concurrently_onlyOneSavedAndOtherIsDuplicate() throws Exception {
        AtomicBoolean overlapped = overlapAtTargetDuplicateCheck();

        List<Throwable> failures = runConcurrently(
                () -> report(ComplaintTargetType.PROJECT, project.getId()),
                () -> report(ComplaintTargetType.PROJECT, project.getId()));

        assertOnlyOneSaved(overlapped, failures, ComplaintErrorReason.DUPLICATE_TARGET, 1);
        assertThat(projectRepository.findById(project.getId()).orElseThrow().isReportBlinded()).isTrue();
    }

    @Test
    @DisplayName("첫 신고가 커밋돼 프로젝트가 가려진 뒤에 들어온 같은 신고도 404가 아니라 409(DUPLICATE_TARGET)로 거부된다")
    void createProject_afterFirstCommitted_isDuplicate() {
        report(ComplaintTargetType.PROJECT, project.getId());

        assertThatThrownBy(() -> report(ComplaintTargetType.PROJECT, project.getId()))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(ComplaintErrorReason.DUPLICATE_TARGET);
        assertThat(countComplaints()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 회원을 동시에 두 번 신고하면 진행 중 신고는 한 건만 저장되고 나머지는 409(DUPLICATE_RESPONDENT)로 거부된다")
    void createDeveloper_concurrently_onlyOneSavedAndOtherIsDuplicate() throws Exception {
        // 회원 신고는 target_id가 null이라 유일 인덱스가 막아 주지 않는다.
        AtomicBoolean overlapped = new AtomicBoolean(true);
        doAnswer(overlapping(overlapped)).when(complaintRepository)
                .existsByComplainantIdAndRespondentMemberIdAndTargetTypeAndStatusIn(any(), any(), any(), any());

        List<Throwable> failures = runConcurrently(this::reportDeveloper, this::reportDeveloper);

        assertOnlyOneSaved(overlapped, failures, ComplaintErrorReason.DUPLICATE_RESPONDENT, 1);
    }

    @Test
    @DisplayName("당일 4건을 신고한 신고자가 서로 다른 대상을 동시에 신고하면 한 건만 저장되고 나머지는 409(DAILY_LIMIT_EXCEEDED)로 거부된다")
    void create_differentTargetsConcurrently_doesNotExceedDailyLimit() throws Exception {
        for (int i = 0; i < 4; i++) {
            ChatMessage other = chatMessageRepository.save(ChatMessage.builder()
                    .chatRoom(room)
                    .sender(respondent)
                    .content("다른 메시지 " + i)
                    .build());
            report(ComplaintTargetType.CHAT, other.getId());
        }

        // 대상이 서로 달라 중복 검사와 유일 인덱스에는 걸리지 않는다. 두 요청이 겹치는 지점은 일일 한도 검사다.
        AtomicBoolean overlapped = new AtomicBoolean(true);
        doAnswer(overlapping(overlapped)).when(complaintRepository)
                .countByComplainantIdAndCreatedAtBetween(any(), any(), any());

        List<Throwable> failures = runConcurrently(
                () -> report(ComplaintTargetType.CHAT, message.getId()),
                () -> report(ComplaintTargetType.PROJECT, project.getId()));

        assertOnlyOneSaved(overlapped, failures, ComplaintErrorReason.DAILY_LIMIT_EXCEEDED, 5);
    }

    @Test
    @DisplayName("중복 사전 검사를 통과한 신고가 신고자·대상 유일 인덱스에 걸리면 409(DUPLICATE_TARGET)로 거부된다")
    void create_uniqueIndexViolation_isDuplicate() {
        // 신고자 행 락으로 직렬화되므로 실제로는 사전 검사가 먼저 거른다. 사전 검사가 놓친 경우의 방어 동작을 확인한다.
        report(ComplaintTargetType.CHAT, message.getId());
        doAnswer(invocation -> false)
                .when(complaintRepository).existsByComplainantIdAndTargetTypeAndTargetId(any(), any(), any());

        assertThatThrownBy(() -> report(ComplaintTargetType.CHAT, message.getId()))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(ComplaintErrorReason.DUPLICATE_TARGET);
        assertThat(countComplaints()).isEqualTo(1);
    }

    @Test
    @DisplayName("신고자·대상 유일 인덱스가 아닌 다른 무결성 위반은 DUPLICATE_TARGET으로 바꾸지 않고 그대로 던진다")
    void create_rethrowsOtherIntegrityViolation() {
        DataIntegrityViolationException other = new DataIntegrityViolationException("다른 제약 위반");
        doThrow(other).when(complaintRepository).saveAndFlush(any());

        assertThatThrownBy(() -> report(ComplaintTargetType.CHAT, message.getId())).isSameAs(other);
        assertThat(countComplaints()).isZero();
    }

    private AtomicBoolean overlapAtTargetDuplicateCheck() {
        AtomicBoolean overlapped = new AtomicBoolean(true);
        doAnswer(overlapping(overlapped)).when(complaintRepository)
                .existsByComplainantIdAndTargetTypeAndTargetId(any(), any(), any());
        return overlapped;
    }

    /**
     * 실제 저장소 쿼리로 검사한 뒤, 다른 요청이 같은 검사를 마치거나 이 요청이 쥔 락에서 대기할 때까지 결과 반환을 미룬다.
     * 제한 시간 안에 어느 쪽도 아니면 두 요청이 겹치지 않은 것이므로 overlapped를 false로 바꾼다.
     */
    private Answer<Object> overlapping(AtomicBoolean overlapped) {
        CountDownLatch bothChecked = new CountDownLatch(2);
        // 저장소 스파이는 인터페이스 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답이 실제 저장소로 위임하므로 그것을 부른다.
        Answer<?> realRepository = mockingDetails(complaintRepository).getMockCreationSettings().getDefaultAnswer();
        return invocation -> {
            Object result = realRepository.answer(invocation);
            bothChecked.countDown();
            if (!awaitOtherCheckedOrBlocked(bothChecked)) {
                overlapped.set(false);
            }
            return result;
        };
    }

    private void assertOnlyOneSaved(AtomicBoolean overlapped, List<Throwable> failures,
                                    ComplaintErrorReason rejectedReason, int expectedComplaints) {
        // 두 요청이 겹치지 않았다면 직렬화가 없어도 통과하므로, 겹쳤을 때만 결과를 인정한다.
        assertThat(overlapped).as("두 요청이 겹쳐 실행됐는지").isTrue();
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(rejectedReason);
        assertThat(countComplaints()).isEqualTo(expectedComplaints);
    }

    /** 두 신고를 서로 다른 스레드에서 동시에 실행하고, 실패한 요청의 예외만 모아 돌려준다. */
    private List<Throwable> runConcurrently(Runnable first, Runnable second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Throwable> failures = new ArrayList<>();
        try {
            List<Future<Throwable>> futures = List.of(
                    executor.submit(() -> catchThrowable(first::run)),
                    executor.submit(() -> catchThrowable(second::run)));
            for (Future<Throwable> future : futures) {
                Throwable failure = future.get(30, TimeUnit.SECONDS);
                if (failure != null) {
                    failures.add(failure);
                }
            }
        } finally {
            executor.shutdownNow();
        }
        return failures;
    }

    private void report(ComplaintTargetType targetType, Long targetId) {
        complaintCommandService.create(complainant, ComplaintReqDTO.CreateReq.builder()
                .targetType(targetType)
                .targetId(targetId)
                .reasonCode(ComplaintReasonCode.ABUSE)
                .build());
    }

    private void reportDeveloper() {
        complaintCommandService.create(complainant, ComplaintReqDTO.CreateReq.builder()
                .targetType(ComplaintTargetType.DEVELOPER)
                .targetNickname(respondent.getNickname())
                .reasonCode(ComplaintReasonCode.ABUSE)
                .build());
    }

    /** 다른 요청이 같은 검사를 마치거나 이 요청이 쥔 락에서 대기할 때까지 기다린다. 제한 시간 안에 어느 쪽도 아니면 false. */
    private boolean awaitOtherCheckedOrBlocked(CountDownLatch bothChecked) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (bothChecked.await(50, TimeUnit.MILLISECONDS) || isAnotherSessionBlockedByThisRequest()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 신고 트랜잭션 안(중복 검사 스텁)에서 부르므로 조회는 그 트랜잭션의 커넥션으로 나간다.
     * 인스턴스 전체의 락 대기가 아니라 이 요청의 세션이 막고 있는 세션만 보므로, 무관한 트랜잭션의 락 대기에는 반응하지 않는다.
     */
    private boolean isAnotherSessionBlockedByThisRequest() {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity a WHERE pg_backend_pid() = ANY (pg_blocking_pids(a.pid)))",
                Boolean.class));
    }

    private Integer countComplaints() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM complaint WHERE complainant_member_id = ?", Integer.class, complainant.getId());
    }

    private Member saveMember(String clerkId, String nickname) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId)
                .name("테스트")
                .nickname(nickname)
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }
}
