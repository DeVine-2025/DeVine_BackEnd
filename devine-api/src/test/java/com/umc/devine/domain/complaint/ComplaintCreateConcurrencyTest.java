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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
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
 * 같은 신고자가 같은 대상을 동시에 신고하면 두 요청 모두 중복 사전 검사를 통과할 수 있다.
 * 두 요청이 실제로 겹치도록 테스트 트랜잭션 없이 커밋된 데이터로 확인하고,
 * 사전 검사가 끝난 뒤 두 요청이 만나도록 맞춰 유일 인덱스(uk_complaint_complainant_target)는 실제 DB에 맡긴다.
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
        assertOnlyOneSavedWhenBothPassPreCheck(ComplaintTargetType.CHAT, message.getId());
    }

    @Test
    @DisplayName("같은 프로젝트를 동시에 두 번 신고하면 한 건만 저장되고 나머지는 409(DUPLICATE_TARGET)로 거부된다")
    void createProject_concurrently_onlyOneSavedAndOtherIsDuplicate() throws Exception {
        assertOnlyOneSavedWhenBothPassPreCheck(ComplaintTargetType.PROJECT, project.getId());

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
    @DisplayName("둘 다 중복 검사를 통과한 뒤 앞선 신고가 커밋돼 일일 한도를 채워도 늦은 신고는 한도 초과가 아니라 409(DUPLICATE_TARGET)로 거부된다")
    void create_afterFirstCommittedFillsDailyLimit_isDuplicateNotDailyLimit() {
        for (int i = 0; i < 4; i++) {
            ChatMessage other = chatMessageRepository.save(ChatMessage.builder()
                    .chatRoom(room)
                    .sender(respondent)
                    .content("다른 메시지 " + i)
                    .build());
            report(ComplaintTargetType.CHAT, other.getId());
        }
        report(ComplaintTargetType.CHAT, message.getId());

        // 늦은 요청의 사전 검사는 앞선 신고가 커밋되기 전에 끝났으므로 '중복 아님'이고, 그 뒤 조회는 실제 DB를 본다.
        AtomicBoolean preCheck = new AtomicBoolean(true);
        doAnswer(invocation -> !preCheck.getAndSet(false) && existsInDb(message.getId()))
                .when(complaintRepository).existsByComplainantIdAndTargetTypeAndTargetId(any(), any(), any());

        assertThatThrownBy(() -> report(ComplaintTargetType.CHAT, message.getId()))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(ComplaintErrorReason.DUPLICATE_TARGET);
        assertThat(countComplaints()).isEqualTo(5);
    }

    private void assertOnlyOneSavedWhenBothPassPreCheck(ComplaintTargetType targetType, Long targetId) throws Exception {
        // 두 요청이 모두 사전 검사에 도달한 뒤에야 저장으로 넘어가게 한다.
        // 이 시점에는 어느 쪽도 저장하지 않았으므로 사전 검사 결과는 둘 다 '중복 아님'이다.
        CyclicBarrier bothChecked = new CyclicBarrier(2);
        doAnswer(invocation -> {
            bothChecked.await(10, TimeUnit.SECONDS);
            return false;
        }).when(complaintRepository).existsByComplainantIdAndTargetTypeAndTargetId(any(), any(), any());

        List<Throwable> failures = runConcurrently(() -> report(targetType, targetId));

        assertThat(failures).hasSize(1);
        assertThat(failures.get(0))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(ComplaintErrorReason.DUPLICATE_TARGET);
        assertThat(countComplaints()).isEqualTo(1);
    }

    /** 같은 신고를 두 스레드에서 동시에 실행하고, 실패한 요청의 예외만 모아 돌려준다. */
    private List<Throwable> runConcurrently(Runnable request) throws Exception {
        Callable<Throwable> task = () -> catchThrowable(request::run);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Throwable> failures = new ArrayList<>();
        try {
            List<Future<Throwable>> futures = List.of(executor.submit(task), executor.submit(task));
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

    @Test
    @DisplayName("같은 회원을 동시에 두 번 신고하면 진행 중 신고는 한 건만 저장되고 나머지는 409(DUPLICATE_RESPONDENT)로 거부된다")
    void createDeveloper_concurrently_onlyOneSavedAndOtherIsDuplicate() throws Exception {
        // 회원 신고는 target_id가 null이라 유일 인덱스가 막아 주지 않는다.
        // 먼저 중복 검사를 마친 요청은 다른 요청이 중복 검사까지 마치거나(직렬화 없음) 이 요청이 쥔 락에서 대기할 때까지(직렬화 있음) 저장을 미룬다.
        // 직렬화가 없으면 두 요청이 모두 '중복 아님'을 본 채 저장하고, 있으면 늦은 요청은 앞선 요청이 커밋된 뒤에 검사한다.
        // 중복 검사 자체는 실제 저장소 쿼리로 한다.
        CountDownLatch bothChecked = new CountDownLatch(2);
        AtomicBoolean overlapped = new AtomicBoolean(true);
        // 저장소 스파이는 인터페이스 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답이 실제 저장소로 위임하므로 그것을 부른다.
        Answer<?> realRepository = mockingDetails(complaintRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object inProgress = realRepository.answer(invocation);
            bothChecked.countDown();
            if (!awaitOtherCheckedOrBlocked(bothChecked)) {
                overlapped.set(false);
            }
            return inProgress;
        }).when(complaintRepository)
                .existsByComplainantIdAndRespondentMemberIdAndTargetTypeAndStatusIn(any(), any(), any(), any());

        List<Throwable> failures = runConcurrently(this::reportDeveloper);

        // 두 요청이 겹치지 않았다면 직렬화가 없어도 통과하므로, 겹쳤을 때만 결과를 인정한다.
        assertThat(overlapped).as("두 요청이 겹쳐 실행됐는지").isTrue();
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0))
                .isInstanceOf(ComplaintException.class)
                .extracting("reason").isEqualTo(ComplaintErrorReason.DUPLICATE_RESPONDENT);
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

    /** 다른 요청이 중복 검사를 마치거나 이 요청이 쥔 락에서 대기할 때까지 기다린다. 제한 시간 안에 어느 쪽도 아니면 false. */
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

    private boolean existsInDb(Long chatMessageId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM complaint WHERE complainant_member_id = ? AND target_type = 'CHAT' AND target_id = ?)",
                Boolean.class, complainant.getId(), chatMessageId));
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
