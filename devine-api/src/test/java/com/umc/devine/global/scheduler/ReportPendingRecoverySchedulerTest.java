package com.umc.devine.global.scheduler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.GitRepoUrlRepository;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.notification.enums.NotificationType;
import com.umc.devine.domain.notification.repository.NotificationRepository;
import com.umc.devine.domain.report.dto.ReportReqDTO;
import com.umc.devine.domain.report.entity.DevReport;
import com.umc.devine.domain.report.entity.ReportEmbedding;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.report.enums.ReportVisibility;
import com.umc.devine.domain.report.exception.ReportException;
import com.umc.devine.domain.report.repository.DevReportRepository;
import com.umc.devine.domain.report.repository.ReportEmbeddingRepository;
import com.umc.devine.domain.report.service.command.ReportCommandService;
import com.umc.devine.domain.ticket.entity.MemberReportCredit;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import com.umc.devine.infrastructure.fastapi.FastApiReportClient;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ExtendWith(OutputCaptureExtension.class)
class ReportPendingRecoverySchedulerTest extends IntegrationTestSupport {

    @Autowired
    private ReportPendingRecoveryScheduler scheduler;

    @MockitoSpyBean
    private ReportCommandService reportCommandService;

    @Autowired
    private DevReportRepository devReportRepository;

    @Autowired
    private ReportEmbeddingRepository reportEmbeddingRepository;

    @Autowired
    private GitRepoUrlRepository gitRepoUrlRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MemberReportCreditRepository memberReportCreditRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private FastApiReportClient fastApiReportClient;

    private Member testMember;
    private GitRepoUrl testGitRepoUrl;

    @BeforeEach
    void setUp() {
        testMember = saveMember("clerk_pending_recovery", "pending_recovery");
        testGitRepoUrl = saveGitRepoUrl(testMember, "https://github.com/test/pending-recovery");
        memberReportCreditRepository.saveAndFlush(MemberReportCredit.of(testMember, 0));
    }

    @AfterEach
    void cleanUp() throws InterruptedException {
        Thread.sleep(500);
        jdbcTemplate.execute("DELETE FROM notification");
        String ours = "SELECT member_id FROM member WHERE clerk_id LIKE 'clerk_pending_recovery%'";
        jdbcTemplate.execute("DELETE FROM report_embedding WHERE dev_report_id IN (SELECT dev_report_id FROM dev_report WHERE git_repo_id IN (SELECT git_repo_id FROM git_repo_url WHERE member_id IN (" + ours + ")))");
        jdbcTemplate.execute("DELETE FROM dev_report WHERE git_repo_id IN (SELECT git_repo_id FROM git_repo_url WHERE member_id IN (" + ours + "))");
        jdbcTemplate.execute("DELETE FROM member_report_credit WHERE member_id IN (" + ours + ")");
        jdbcTemplate.execute("DELETE FROM git_repo_url WHERE member_id IN (" + ours + ")");
        jdbcTemplate.execute("DELETE FROM member WHERE clerk_id LIKE 'clerk_pending_recovery%'");
    }

    @Test
    @DisplayName("기준 시간이 지난 진행 중 리포트는 삭제되고 생성권이 돌아오며 실패 알림이 저장된다")
    void expiresStalePendingReports(CapturedOutput output) throws InterruptedException {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));

        scheduler.expireStalePendingReports();

        assertThat(output.getOut()).contains("REPORT_STALLED");

        assertDeleted(main);
        assertDeleted(detail);
        assertThat(remainingCredit(testMember)).isEqualTo(1);
        Thread.sleep(500);
        assertThat(notificationRepository.findAll())
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.getReceiver().getId()).isEqualTo(testMember.getId());
                    assertThat(notification.getType()).isEqualTo(NotificationType.REPORT_FAILED);
                    assertThat(notification.getReferenceId()).isEqualTo(main.getId());
                });
    }

    @Test
    @DisplayName("무상분으로 만든 정체 리포트는 무상분으로 생성권을 돌려준다")
    void expiresStalePendingReportsRefundingFreeCredit() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));
        jdbcTemplate.update("UPDATE dev_report SET credit_source = 'FREE' WHERE dev_report_id IN (?, ?)",
                main.getId(), detail.getId());

        scheduler.expireStalePendingReports();

        MemberReportCredit credit = memberReportCreditRepository.findByMember(testMember).orElseThrow();
        assertThat(credit.getFreeCount()).isEqualTo(1);
        assertThat(credit.getPaidCount()).isZero();
    }

    @Test
    @DisplayName("기준 시각이 MAIN과 DETAIL 생성 시각 사이에 걸려도 두 리포트를 함께 정리한다")
    void expiresDetailCreatedJustAfterThreshold() {
        LocalDateTime createdBefore = minutesAgo(30);
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, createdBefore.minusSeconds(1));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, createdBefore.plusSeconds(1));

        reportCommandService.expireStalePendingReport(main.getId(), createdBefore);

        assertDeleted(main);
        assertDeleted(detail);
        assertThat(remainingCredit(testMember)).isEqualTo(1);
    }

    @Test
    @DisplayName("임베딩이 먼저 저장된 진행 중 리포트도 임베딩과 함께 삭제된다")
    void expiresPendingReportWithEmbedding() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));
        reportEmbeddingRepository.saveAndFlush(ReportEmbedding.builder().devReport(main).build());

        scheduler.expireStalePendingReports();

        assertDeleted(main);
        assertDeleted(detail);
        assertThat(reportEmbeddingRepository.existsByDevReportId(main.getId())).isFalse();
        assertThat(remainingCredit(testMember)).isEqualTo(1);
    }

    @Test
    @DisplayName("오류 메시지 없는 실패 콜백 뒤에 정리가 돌아도 생성권은 한 번만 돌아온다")
    void failedCallbackWithoutMessageIsRefundedOnce() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));
        reportCommandService.processCallback(ReportReqDTO.CallbackReq.builder()
                .mainReportId(main.getId())
                .detailReportId(detail.getId())
                .status(ReportReqDTO.CallbackStatus.FAILED)
                .build());

        scheduler.expireStalePendingReports();

        assertFailed(main);
        assertFailed(detail);
        assertThat(remainingCredit(testMember)).isEqualTo(1);
    }

    @Test
    @DisplayName("공개 범위 변경이 읽은 뒤 성공 콜백이 먼저 커밋돼도 완료 결과가 유지된다")
    void visibilityUpdateDoesNotRevertCompletion() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(1));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(1));
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            devReportRepository.findById(main.getId()).orElseThrow();
            requiresNew.executeWithoutResult(inner -> reportCommandService.processCallback(successCallback(main, detail)));
            reportCommandService.updateVisibility(testMember.getId(), main.getId(),
                    ReportReqDTO.UpdateVisibilityReq.builder().visibility(ReportVisibility.PRIVATE).build());
        });

        DevReport saved = devReportRepository.findById(main.getId()).orElseThrow();
        assertThat(saved.getCompletedAt()).isNotNull();
        assertThat(saved.getContent()).isNotNull();
        assertThat(saved.getVisibility()).isEqualTo(ReportVisibility.PRIVATE);
    }

    @Test
    @DisplayName("기준 시간이 지나지 않은 진행 중 리포트는 건드리지 않는다")
    void ignoresFreshPendingReports() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(29));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(29));

        scheduler.expireStalePendingReports();

        assertPending(main);
        assertPending(detail);
        assertThat(remainingCredit(testMember)).isZero();
    }

    @Test
    @DisplayName("완료되거나 실패한 리포트는 오래돼도 건드리지 않는다")
    void ignoresFinishedReports() {
        GitRepoUrl failedRepo = saveGitRepoUrl(testMember, "https://github.com/test/pending-recovery-failed");
        DevReport completedMain = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(60));
        DevReport failedMain = savePendingReport(failedRepo, ReportType.MAIN, minutesAgo(60));
        jdbcTemplate.update("UPDATE dev_report SET completed_at = now() WHERE dev_report_id = ?", completedMain.getId());
        jdbcTemplate.update("UPDATE dev_report SET error_message = 'AI 서버 장애' WHERE dev_report_id = ?", failedMain.getId());

        scheduler.expireStalePendingReports();

        DevReport completed = devReportRepository.findById(completedMain.getId()).orElseThrow();
        assertThat(completed.getCompletedAt()).isNotNull();
        assertThat(completed.getErrorMessage()).isNull();
        assertThat(devReportRepository.findById(failedMain.getId()).orElseThrow().getErrorMessage()).isEqualTo("AI 서버 장애");
        assertThat(remainingCredit(testMember)).isZero();
    }

    @Test
    @DisplayName("조회 뒤 콜백이 먼저 끝낸 리포트는 환불·알림 없이 그대로 둔다")
    void skipsReportsFinishedAfterLookup() throws InterruptedException {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));
        jdbcTemplate.update("UPDATE dev_report SET completed_at = now() WHERE git_repo_id = ?", testGitRepoUrl.getId());

        reportCommandService.expireStalePendingReport(main.getId(), minutesAgo(30));

        assertThat(devReportRepository.findById(main.getId()).orElseThrow().getErrorMessage()).isNull();
        assertThat(devReportRepository.findById(detail.getId()).orElseThrow().getErrorMessage()).isNull();
        assertThat(remainingCredit(testMember)).isZero();
        Thread.sleep(500);
        assertThat(notificationRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("조회 뒤 실패로 끝나고 같은 레포로 새로 요청된 리포트는 건드리지 않는다")
    void keepsNewReportCreatedAfterLookup() {
        DevReport oldMain = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        jdbcTemplate.update("UPDATE dev_report SET error_message = 'AI 서버 장애' WHERE dev_report_id = ?", oldMain.getId());
        DevReport newMain = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(1));

        reportCommandService.expireStalePendingReport(oldMain.getId(), minutesAgo(30));

        assertPending(newMain);
        assertThat(remainingCredit(testMember)).isZero();
    }

    @Test
    @DisplayName("정리된 뒤 도착한 성공 콜백은 리포트를 찾지 못해 거절되고 생성권은 한 번만 돌아온다")
    void lateCallbackAfterExpiryIsRejected() {
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));
        scheduler.expireStalePendingReports();

        assertThatThrownBy(() -> reportCommandService.processCallback(successCallback(main, detail)))
                .isInstanceOf(ReportException.class);

        assertDeleted(main);
        assertDeleted(detail);
        assertThat(remainingCredit(testMember)).isEqualTo(1);
    }

    @Test
    @DisplayName("탈퇴한 회원의 리포트는 삭제만 하고 생성권 반환·알림은 하지 않는다")
    void withdrawnMemberGetsNoRefundOrNotification() throws InterruptedException {
        jdbcTemplate.update("UPDATE member SET used = ? WHERE member_id = ?", MemberStatus.DELETED.name(), testMember.getId());
        DevReport main = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport detail = savePendingReport(testGitRepoUrl, ReportType.DETAIL, minutesAgo(31));

        scheduler.expireStalePendingReports();

        assertDeleted(main);
        assertDeleted(detail);
        assertThat(remainingCredit(testMember)).isZero();
        Thread.sleep(500);
        assertThat(notificationRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("한 레포 처리 중 예외가 나도 나머지 레포는 정리된다")
    void continuesAfterOneRepoFails() {
        Member otherMember = saveMember("clerk_pending_recovery_other", "pending_recovery_o");
        memberReportCreditRepository.saveAndFlush(MemberReportCredit.of(otherMember, 0));
        GitRepoUrl otherRepo = saveGitRepoUrl(otherMember, "https://github.com/test/pending-recovery-other");
        DevReport brokenMain = savePendingReport(testGitRepoUrl, ReportType.MAIN, minutesAgo(31));
        DevReport otherMain = savePendingReport(otherRepo, ReportType.MAIN, minutesAgo(31));
        doThrow(new IllegalStateException("boom"))
                .when(reportCommandService).expireStalePendingReport(eq(brokenMain.getId()), any());

        scheduler.expireStalePendingReports();

        assertPending(brokenMain);
        assertDeleted(otherMain);
        assertThat(remainingCredit(otherMember)).isEqualTo(1);
    }

    private LocalDateTime minutesAgo(long minutes) {
        return LocalDateTime.now().minusMinutes(minutes);
    }

    private Member saveMember(String clerkId, String nickname) {
        return memberRepository.saveAndFlush(Member.builder()
                .clerkId(clerkId)
                .name("정체복구")
                .nickname(nickname)
                .mainType(MemberMainType.DEVELOPER)
                .disclosure(true)
                .used(MemberStatus.ACTIVE)
                .build());
    }

    private GitRepoUrl saveGitRepoUrl(Member member, String gitUrl) {
        return gitRepoUrlRepository.saveAndFlush(GitRepoUrl.builder()
                .member(member)
                .gitUrl(gitUrl)
                .build());
    }

    private DevReport savePendingReport(GitRepoUrl gitRepoUrl, ReportType reportType, LocalDateTime createdAt) {
        DevReport saved = devReportRepository.saveAndFlush(DevReport.builder()
                .gitRepoUrl(gitRepoUrl)
                .reportType(reportType)
                .build());
        jdbcTemplate.update("UPDATE dev_report SET created_at = ? WHERE dev_report_id = ?", createdAt, saved.getId());
        return saved;
    }

    private ReportReqDTO.CallbackReq successCallback(DevReport main, DevReport detail) {
        ObjectNode content = new ObjectMapper().createObjectNode();
        content.putObject("main").put("summary", "done");
        content.putObject("detail").put("summary", "done");
        return ReportReqDTO.CallbackReq.builder()
                .mainReportId(main.getId())
                .detailReportId(detail.getId())
                .status(ReportReqDTO.CallbackStatus.SUCCESS)
                .content(content)
                .build();
    }

    private void assertDeleted(DevReport report) {
        assertThat(devReportRepository.existsById(report.getId())).isFalse();
    }

    private void assertFailed(DevReport report) {
        DevReport saved = devReportRepository.findById(report.getId()).orElseThrow();
        assertThat(saved.getErrorMessage()).isNotNull();
        assertThat(saved.getCompletedAt()).isNull();
    }

    private void assertPending(DevReport report) {
        DevReport saved = devReportRepository.findById(report.getId()).orElseThrow();
        assertThat(saved.getErrorMessage()).isNull();
        assertThat(saved.getCompletedAt()).isNull();
    }

    private int remainingCredit(Member member) {
        return memberReportCreditRepository.findByMember(member).orElseThrow().getRemainingCount();
    }
}
