package com.umc.devine.domain.notification.event;

import com.umc.devine.domain.notification.enums.NotificationType;
import com.umc.devine.domain.notification.service.command.NotificationCommandService;
import com.umc.devine.domain.report.event.ReportNotificationEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
class ReportNotificationEventListenerTest {

    private static final String GIT_URL = "https://github.com/devine/report-repo";

    @Mock
    private NotificationCommandService notificationCommandService;

    @InjectMocks
    private ReportNotificationEventListener listener;

    private static ReportNotificationEvent event(boolean success) {
        return ReportNotificationEvent.builder()
                .receiverId(10L)
                .reportId(1L)
                .gitUrl(GIT_URL)
                .success(success)
                .build();
    }

    @Test
    @DisplayName("리포트 생성 성공 이벤트는 REPORT_COMPLETED 알림을 만든다")
    void success_createsCompletedNotification() {
        listener.handleReportNotification(event(true));

        then(notificationCommandService).should()
                .create(NotificationType.REPORT_COMPLETED, 10L, null, GIT_URL, 1L);
    }

    @Test
    @DisplayName("리포트 생성 실패 이벤트는 REPORT_FAILED 알림을 만든다")
    void failure_createsFailedNotification() {
        listener.handleReportNotification(event(false));

        then(notificationCommandService).should()
                .create(NotificationType.REPORT_FAILED, 10L, null, GIT_URL, 1L);
    }

    @Test
    @DisplayName("알림 생성 중 예외가 나도 밖으로 전파하지 않는다")
    void createFails_doesNotPropagate() {
        given(notificationCommandService.create(any(), any(), any(), any(), any()))
                .willThrow(new IllegalStateException("알림 저장 실패"));

        assertThatCode(() -> listener.handleReportNotification(event(true))).doesNotThrowAnyException();
    }
}
