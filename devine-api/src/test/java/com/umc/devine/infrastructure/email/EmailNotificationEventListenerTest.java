package com.umc.devine.infrastructure.email;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

@ExtendWith(MockitoExtension.class)
class EmailNotificationEventListenerTest {

    private static final EmailNotificationEvent EVENT = EmailNotificationEvent.builder()
            .to("member@example.com")
            .subject("[DeVine] 신고 처리 결과 안내")
            .body("신고가 처리되었습니다.")
            .build();

    @Mock
    private EmailSender emailSender;

    @InjectMocks
    private EmailNotificationEventListener listener;

    @Test
    @DisplayName("이벤트의 수신자, 제목, 본문으로 메일을 보낸다")
    void sendsMail() {
        listener.handleEmailNotification(EVENT);

        then(emailSender).should().send("member@example.com", "[DeVine] 신고 처리 결과 안내", "신고가 처리되었습니다.");
    }

    @Test
    @DisplayName("메일 발송 중 예외가 나도 밖으로 전파하지 않는다")
    void sendFails_doesNotPropagate() {
        willThrow(new EmailSendException("Brevo 이메일 발송 실패", new RuntimeException("503")))
                .given(emailSender).send("member@example.com", "[DeVine] 신고 처리 결과 안내", "신고가 처리되었습니다.");

        assertThatCode(() -> listener.handleEmailNotification(EVENT)).doesNotThrowAnyException();
    }
}
