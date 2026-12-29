package com.umc.devine.infrastructure.email;

import com.umc.devine.global.util.LogMasks;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

@Slf4j
public class SmtpEmailSender implements EmailSender {

    private final JavaMailSender mailSender;
    private final String fromEmail;
    private final String fromName;

    public SmtpEmailSender(JavaMailSender mailSender, String fromEmail, String fromName) {
        this.mailSender = mailSender;
        this.fromEmail = fromEmail;
        this.fromName = fromName;
    }

    @Override
    public void send(String to, String subject, String body) {
        try {
            sendOrThrow(to, subject, body);
        } catch (EmailSendException e) {
        }
    }

    @Override
    public void sendOrThrow(String to, String subject, String body) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(fromEmail, fromName);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, true);

            mailSender.send(message);
            log.info("[SmtpEmailSender] 이메일 발송 성공 - to: {}", LogMasks.email(to));
        } catch (Exception e) {
            // SMTP 서버는 거부 메시지에 받는 사람 주소를 담아 보낸다
            String error = String.valueOf(e.getMessage()).replace(String.valueOf(to), String.valueOf(LogMasks.email(to)));
            log.error("[SmtpEmailSender] 이메일 발송 실패 - to: {}, error: {}", LogMasks.email(to), error);
            throw new EmailSendException("SMTP 이메일 발송 실패", e);
        }
    }
}
