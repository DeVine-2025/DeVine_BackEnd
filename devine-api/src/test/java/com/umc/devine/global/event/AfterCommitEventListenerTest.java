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
import org.springframework.core.Ordered;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;

/**
 * 커밋 후 비동기로 실행되는 이벤트 리스너(@Async + AFTER_COMMIT) 5종이 트랜잭션 결과에 따라 실행되는지 검증한다.
 * IntegrationTestSupport의 @Transactional은 테스트 끝에 롤백되어 리스너가 실행되지 않으므로 NOT_SUPPORTED로 끄고,
 * TransactionTemplate으로 직접 커밋/롤백한다.
 * 비동기 실행기(asyncTaskExecutor)를 Mock으로 바꿔 작업이 언제 제출됐는지 기록하고, 제출된 작업은 테스트 스레드에서 직접 실행한다.
 * 스레드 풀의 실행 순서에 기대지 않으므로 커밋 전 실행(BEFORE_COMMIT)이나 롤백 시 실행(AFTER_COMPLETION)으로 바뀌면 항상 실패한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AfterCommitEventListenerTest extends IntegrationTestSupport {

    private static final String COMMITTED = "커밋 완료";
    private static final String SUBMITTED = "비동기 작업 제출";

    @Autowired private ApplicationEventPublisher eventPublisher;
    @Autowired private PlatformTransactionManager transactionManager;

    @MockitoBean(name = "asyncTaskExecutor") private Executor asyncTaskExecutor;

    // 각 리스너가 처음 호출하는 협력 객체. 제출된 작업을 실행한 뒤 이 호출로 리스너가 실행됐는지 확인한다.
    @MockitoBean private ClerkApiClient clerkApiClient;
    @MockitoBean private ProjectRepository projectRepository;
    @MockitoBean private NotificationCommandService notificationCommandService;
    @MockitoBean private EmailSender emailSender;
    @MockitoBean private OutboxTaskProcessor outboxTaskProcessor;

    private final List<String> timeline = new ArrayList<>();
    private final List<Runnable> submittedTasks = new ArrayList<>();

    @BeforeEach
    void setUp() {
        willAnswer(invocation -> {
            timeline.add(SUBMITTED);
            submittedTasks.add(invocation.getArgument(0));
            return null;
        }).given(asyncTaskExecutor).execute(any(Runnable.class));
    }

    private void publishAndCommit(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 리스너의 커밋 후 콜백(LOWEST_PRECEDENCE)보다 먼저 불려 DB 커밋이 끝난 시점을 기록한다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public int getOrder() {
                    return Ordered.HIGHEST_PRECEDENCE;
                }

                @Override
                public void afterCommit() {
                    timeline.add(COMMITTED);
                }
            });
            eventPublisher.publishEvent(event);
        });
    }

    private void publishAndRollback(Object event) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            eventPublisher.publishEvent(event);
            status.setRollbackOnly();
        });
    }

    /** 커밋이 끝난 뒤에 작업이 한 건 제출됐는지 확인하고, 그 작업을 실행한다. */
    private void assertSubmittedAfterCommitAndRun() {
        assertThat(timeline).containsExactly(COMMITTED, SUBMITTED);
        submittedTasks.forEach(Runnable::run);
    }

    private void assertNothingSubmitted() {
        assertThat(submittedTasks).isEmpty();
    }

    private static ReportCreatedEvent reportCreated() {
        return ReportCreatedEvent.builder()
                .mainReportId(-1L).detailReportId(-2L)
                .gitUrl("https://github.com/devine/after-commit")
                .clerkId("clerk_after_commit").memberId(-1L)
                .build();
    }

    private static ProjectEmbeddingEvent projectEmbedding() {
        return ProjectEmbeddingEvent.builder().projectId(1L).content("프로젝트 소개").build();
    }

    private static ReportNotificationEvent reportNotification() {
        return ReportNotificationEvent.builder()
                .receiverId(10L).reportId(1L).gitUrl("https://github.com/devine/after-commit").success(true)
                .build();
    }

    private static EmailNotificationEvent email() {
        return EmailNotificationEvent.builder().to("member@example.com").subject("제목").body("본문").build();
    }

    @Test
    @DisplayName("리포트 생성 이벤트: 커밋된 뒤 FastAPI 요청 리스너가 비동기로 실행된다")
    void reportCreated_runsAfterCommit() {
        // 토큰 조회에서 멈춰야 실제 GitHub·FastAPI를 호출하지 않는다. 이어지는 전송 실패 처리는 없는 리포트라 아무것도 바꾸지 않는다.
        given(clerkApiClient.getGitHubAccessToken(anyString()))
                .willThrow(new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND));

        publishAndCommit(reportCreated());

        assertSubmittedAfterCommitAndRun();
        then(clerkApiClient).should().getGitHubAccessToken("clerk_after_commit");
    }

    @Test
    @DisplayName("리포트 생성 이벤트: 롤백되면 FastAPI 요청 리스너가 실행되지 않는다")
    void reportCreated_skippedOnRollback() {
        publishAndRollback(reportCreated());

        assertNothingSubmitted();
        then(clerkApiClient).should(never()).getGitHubAccessToken(anyString());
    }

    @Test
    @DisplayName("프로젝트 임베딩 이벤트: 커밋된 뒤 임베딩 요청 리스너가 비동기로 실행된다")
    void projectEmbedding_runsAfterCommit() {
        publishAndCommit(projectEmbedding());

        assertSubmittedAfterCommitAndRun();
        then(projectRepository).should().findById(1L);
    }

    @Test
    @DisplayName("프로젝트 임베딩 이벤트: 롤백되면 임베딩 요청 리스너가 실행되지 않는다")
    void projectEmbedding_skippedOnRollback() {
        publishAndRollback(projectEmbedding());

        assertNothingSubmitted();
        then(projectRepository).should(never()).findById(1L);
    }

    @Test
    @DisplayName("리포트 알림 이벤트: 커밋된 뒤 알림 생성 리스너가 비동기로 실행된다")
    void reportNotification_runsAfterCommit() {
        publishAndCommit(reportNotification());

        assertSubmittedAfterCommitAndRun();
        then(notificationCommandService).should()
                .create(NotificationType.REPORT_COMPLETED, 10L, null, "https://github.com/devine/after-commit", 1L);
    }

    @Test
    @DisplayName("리포트 알림 이벤트: 롤백되면 알림 생성 리스너가 실행되지 않는다")
    void reportNotification_skippedOnRollback() {
        publishAndRollback(reportNotification());

        assertNothingSubmitted();
        then(notificationCommandService).should(never()).create(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("이메일 이벤트: 커밋된 뒤 메일 발송 리스너가 비동기로 실행된다")
    void email_runsAfterCommit() {
        publishAndCommit(email());

        assertSubmittedAfterCommitAndRun();
        then(emailSender).should().send("member@example.com", "제목", "본문");
    }

    @Test
    @DisplayName("이메일 이벤트: 롤백되면 메일 발송 리스너가 실행되지 않는다")
    void email_skippedOnRollback() {
        publishAndRollback(email());

        assertNothingSubmitted();
        then(emailSender).should(never()).send(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("아웃박스 등록 이벤트: 커밋된 뒤 아웃박스 처리 리스너가 비동기로 실행된다")
    void outboxEnqueued_runsAfterCommit() {
        publishAndCommit(new OutboxTaskEnqueuedEvent());

        assertSubmittedAfterCommitAndRun();
        then(outboxTaskProcessor).should().processDue();
    }

    @Test
    @DisplayName("아웃박스 등록 이벤트: 롤백되면 아웃박스 처리 리스너가 실행되지 않는다")
    void outboxEnqueued_skippedOnRollback() {
        publishAndRollback(new OutboxTaskEnqueuedEvent());

        assertNothingSubmitted();
        then(outboxTaskProcessor).should(never()).processDue();
    }
}
