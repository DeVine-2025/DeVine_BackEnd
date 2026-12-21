package com.umc.devine.global.event;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.notification.enums.NotificationType;
import com.umc.devine.domain.notification.service.command.NotificationCommandService;
import com.umc.devine.domain.project.event.ProjectEmbeddingEvent;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.domain.report.event.ReportCreatedEvent;
import com.umc.devine.domain.report.event.ReportNotificationEvent;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.email.EmailNotificationEvent;
import com.umc.devine.infrastructure.email.EmailSender;
import com.umc.devine.infrastructure.outbox.OutboxTaskEnqueuedEvent;
import com.umc.devine.infrastructure.outbox.OutboxTaskProcessor;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;

/**
 * 커밋 후 비동기로 실행되는 이벤트 리스너(@Async + AFTER_COMMIT) 5종이 트랜잭션 결과에 따라 실행되는지 검증한다.
 * IntegrationTestSupport의 @Transactional은 테스트 끝에 롤백되어 리스너가 실행되지 않으므로 NOT_SUPPORTED로 끄고,
 * TransactionTemplate으로 직접 커밋/롤백한다. 리스너는 다른 스레드에서 실행되므로 Mockito timeout()으로 호출을 기다린다.
 * 각 리스너가 처음 호출하는 협력 객체만 Mock으로 두어, 그 호출 여부로 리스너 실행 여부를 판단한다.
 * 롤백 검증은 롤백 뒤 커밋한 이벤트가 처리될 때까지 기다린 다음 롤백한 이벤트가 처리되지 않았는지 확인한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AfterCommitEventListenerTest extends IntegrationTestSupport {

    private static final long WAIT_MILLIS = 5_000;
    private static final Long COMMITTED = 1L;
    private static final Long ROLLED_BACK = 2L;

    @Autowired private ApplicationEventPublisher eventPublisher;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoBean private ClerkApiClient clerkApiClient;
    @MockitoBean private ProjectRepository projectRepository;
    @MockitoBean private NotificationCommandService notificationCommandService;
    @MockitoBean private EmailSender emailSender;
    @MockitoBean private OutboxTaskProcessor outboxTaskProcessor;

    @BeforeEach
    void setUp() {
        // 토큰 조회에서 멈춰야 실제 GitHub·FastAPI를 호출하지 않는다. 이어지는 전송 실패 처리는 없는 리포트라 아무것도 바꾸지 않는다.
        given(clerkApiClient.getGitHubAccessToken(anyString()))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));
    }

    private void publishAndCommit(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> eventPublisher.publishEvent(event));
    }

    private void publishAndRollback(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            eventPublisher.publishEvent(event);
            status.setRollbackOnly();
        });
    }

    private static ReportCreatedEvent reportCreated(Long id) {
        return ReportCreatedEvent.builder()
                .mainReportId(-id).detailReportId(-id - 100)
                .gitUrl("https://github.com/devine/after-commit")
                .clerkId("clerk_after_commit_" + id).memberId(-id)
                .build();
    }

    private static ProjectEmbeddingEvent projectEmbedding(Long id) {
        return ProjectEmbeddingEvent.builder().projectId(id).content("프로젝트 소개").build();
    }

    private static ReportNotificationEvent reportNotification(Long id) {
        return ReportNotificationEvent.builder()
                .receiverId(10L).reportId(id).gitUrl("https://github.com/devine/after-commit").success(true)
                .build();
    }

    private static EmailNotificationEvent email(Long id) {
        return EmailNotificationEvent.builder().to("member" + id + "@example.com").subject("제목").body("본문").build();
    }

    @Test
    @DisplayName("리포트 생성 이벤트: 커밋되면 FastAPI 요청 리스너가 실행된다")
    void reportCreated_runsAfterCommit() {
        publishAndCommit(reportCreated(COMMITTED));

        then(clerkApiClient).should(timeout(WAIT_MILLIS)).getGitHubAccessToken("clerk_after_commit_" + COMMITTED);
    }

    @Test
    @DisplayName("리포트 생성 이벤트: 롤백되면 FastAPI 요청 리스너가 실행되지 않는다")
    void reportCreated_skippedOnRollback() {
        publishAndRollback(reportCreated(ROLLED_BACK));
        publishAndCommit(reportCreated(COMMITTED));

        then(clerkApiClient).should(timeout(WAIT_MILLIS)).getGitHubAccessToken("clerk_after_commit_" + COMMITTED);
        then(clerkApiClient).should(never()).getGitHubAccessToken("clerk_after_commit_" + ROLLED_BACK);
    }

    @Test
    @DisplayName("프로젝트 임베딩 이벤트: 커밋되면 임베딩 요청 리스너가 실행된다")
    void projectEmbedding_runsAfterCommit() {
        publishAndCommit(projectEmbedding(COMMITTED));

        then(projectRepository).should(timeout(WAIT_MILLIS)).findById(COMMITTED);
    }

    @Test
    @DisplayName("프로젝트 임베딩 이벤트: 롤백되면 임베딩 요청 리스너가 실행되지 않는다")
    void projectEmbedding_skippedOnRollback() {
        publishAndRollback(projectEmbedding(ROLLED_BACK));
        publishAndCommit(projectEmbedding(COMMITTED));

        then(projectRepository).should(timeout(WAIT_MILLIS)).findById(COMMITTED);
        then(projectRepository).should(never()).findById(ROLLED_BACK);
    }

    @Test
    @DisplayName("리포트 알림 이벤트: 커밋되면 알림 생성 리스너가 실행된다")
    void reportNotification_runsAfterCommit() {
        publishAndCommit(reportNotification(COMMITTED));

        then(notificationCommandService).should(timeout(WAIT_MILLIS))
                .create(any(NotificationType.class), any(), any(), any(), eq(COMMITTED));
    }

    @Test
    @DisplayName("리포트 알림 이벤트: 롤백되면 알림 생성 리스너가 실행되지 않는다")
    void reportNotification_skippedOnRollback() {
        publishAndRollback(reportNotification(ROLLED_BACK));
        publishAndCommit(reportNotification(COMMITTED));

        then(notificationCommandService).should(timeout(WAIT_MILLIS))
                .create(any(NotificationType.class), any(), any(), any(), eq(COMMITTED));
        then(notificationCommandService).should(never())
                .create(any(NotificationType.class), any(), any(), any(), eq(ROLLED_BACK));
    }

    @Test
    @DisplayName("이메일 이벤트: 커밋되면 메일 발송 리스너가 실행된다")
    void email_runsAfterCommit() {
        publishAndCommit(email(COMMITTED));

        then(emailSender).should(timeout(WAIT_MILLIS)).send(eq("member" + COMMITTED + "@example.com"), anyString(), anyString());
    }

    @Test
    @DisplayName("이메일 이벤트: 롤백되면 메일 발송 리스너가 실행되지 않는다")
    void email_skippedOnRollback() {
        publishAndRollback(email(ROLLED_BACK));
        publishAndCommit(email(COMMITTED));

        then(emailSender).should(timeout(WAIT_MILLIS)).send(eq("member" + COMMITTED + "@example.com"), anyString(), anyString());
        then(emailSender).should(never()).send(eq("member" + ROLLED_BACK + "@example.com"), anyString(), anyString());
    }

    @Test
    @DisplayName("아웃박스 등록 이벤트: 커밋되면 아웃박스 처리 리스너가 실행된다")
    void outboxEnqueued_runsAfterCommit() {
        publishAndCommit(new OutboxTaskEnqueuedEvent());

        then(outboxTaskProcessor).should(timeout(WAIT_MILLIS)).processDue();
    }

    @Test
    @DisplayName("아웃박스 등록 이벤트: 롤백되면 아웃박스 처리 리스너가 실행되지 않는다")
    void outboxEnqueued_skippedOnRollback() {
        // 이벤트에 구분할 값이 없으므로, 롤백 1건 + 커밋 1건 뒤 처리가 한 번만 일어났는지 본다.
        publishAndRollback(new OutboxTaskEnqueuedEvent());
        publishAndCommit(new OutboxTaskEnqueuedEvent());

        then(outboxTaskProcessor).should(timeout(WAIT_MILLIS)).processDue();
        then(outboxTaskProcessor).should(times(1)).processDue();
    }
}
