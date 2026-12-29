package com.umc.devine.infrastructure.email;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

@ExtendWith(OutputCaptureExtension.class)
class EmailLogMaskingTest {

    private static final String TO = "hong.gildong@example.com";

    @Test
    @DisplayName("SMTP 서버가 거부 메시지에 주소를 담아 보내도 로그에는 가려서 남긴다")
    void smtpRejection(CapturedOutput output) {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        given(mailSender.createMimeMessage()).willReturn(new MimeMessage((Session) null));
        willThrow(new MailSendException("550 5.1.1 <" + TO + "> user unknown"))
                .given(mailSender).send(any(MimeMessage.class));

        new SmtpEmailSender(mailSender, "from@example.com", "devine").send(TO, "제목", "본문");

        assertThat(output.getOut()).contains("550 5.1.1 <h***@example.com> user unknown").doesNotContain(TO);
    }

    @Test
    @DisplayName("알림 발송 리스너의 실패 로그도 주소를 가린다")
    void listenerFailure(CapturedOutput output) {
        EmailSender emailSender = mock(EmailSender.class);
        willThrow(new IllegalStateException("발송 불가")).given(emailSender).send(any(), any(), any());
        EmailNotificationEvent event = mock(EmailNotificationEvent.class);
        given(event.getTo()).willReturn(TO);

        new EmailNotificationEventListener(emailSender).handleEmailNotification(event);

        assertThat(output.getOut()).contains("h***@example.com").doesNotContain(TO);
    }
}
