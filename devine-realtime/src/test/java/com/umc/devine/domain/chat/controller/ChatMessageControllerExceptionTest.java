package com.umc.devine.domain.chat.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.chat.controller.ChatMessageController.StompErrorRes;
import com.umc.devine.domain.chat.dto.ChatReqDTO;
import com.umc.devine.domain.chat.service.command.ChatCommandService;
import com.umc.devine.global.exception.DomainErrorReason;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.validation.BeanPropertyBindingResult;

import java.security.Principal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ChatMessageControllerExceptionTest {

    @Mock ChatCommandService chatCommandService;
    @Mock SimpMessagingTemplate messagingTemplate;
    @InjectMocks ChatMessageController controller;

    private final Principal principal = () -> "user-1";

    @Test
    @DisplayName("도메인 예외는 정의된 에러 코드와 메시지만 전달한다")
    void domainExceptionSendsDefinedCodeAndMessage() {
        DomainErrorReason reason = new DomainErrorReason() {
            public HttpStatus getStatus() { return HttpStatus.FORBIDDEN; }
            public String getCode() { return "CHAT403_1"; }
            public String getMessage() { return "채팅방 멤버가 아닙니다."; }
        };

        controller.handleDomainException(new DomainException(reason), principal);

        StompErrorRes payload = capturePayload();
        assertThat(payload.code()).isEqualTo("CHAT403_1");
        assertThat(payload.error()).isEqualTo("채팅방 멤버가 아닙니다.");
        assertThat(payload.errors()).isNull();
    }

    @Test
    @DisplayName("검증 실패는 필드별 안내만 전달하고 바인딩 상세(클래스 이름 등)는 담지 않는다")
    void validationFailureSendsFieldMessagesOnly() throws Exception {
        ChatReqDTO.SendMessageReq request = new ChatReqDTO.SendMessageReq("");
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(request, "sendMessageReq");
        bindingResult.rejectValue("content", "Size", "메시지는 1~1000자여야 합니다.");
        MethodParameter parameter = new MethodParameter(
                ChatMessageController.class.getMethod(
                        "sendMessage", Long.class, ChatReqDTO.SendMessageReq.class, Principal.class), 1);
        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(
                MessageBuilder.withPayload("{}").build(), parameter, bindingResult);

        controller.handleValidation(ex, principal);

        StompErrorRes payload = capturePayload();
        assertThat(payload.code()).isEqualTo(GeneralErrorReason.VALID_FAIL.getCode());
        assertThat(payload.error()).isEqualTo(GeneralErrorReason.VALID_FAIL.getMessage());
        assertThat(payload.errors()).isEqualTo(Map.of("content", "메시지는 1~1000자여야 합니다."));
        assertThat(new ObjectMapper().writeValueAsString(payload))
                .doesNotContain("ChatReqDTO", "sendMessageReq", "BindingResult");
    }

    @Test
    @DisplayName("그 외 예외는 예외 메시지(SQL, 제약 이름 등)를 알림에 담지 않는다")
    void unhandledExceptionDoesNotExposeMessage() throws Exception {
        RuntimeException ex = new RuntimeException(
                "could not execute statement [ERROR: duplicate key value violates unique constraint \"chat_room_member_unique\"]");

        controller.handleException(ex, principal);

        StompErrorRes payload = capturePayload();
        assertThat(payload.code()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getCode());
        assertThat(payload.error()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getMessage());
        assertThat(new ObjectMapper().writeValueAsString(payload))
                .doesNotContain("chat_room_member_unique", "could not execute statement");
    }

    @Test
    @DisplayName("예외 메시지가 null이어도 오류 알림이 전달된다")
    void nullMessageExceptionStillNotifies() {
        controller.handleException(new NullPointerException(), principal);

        StompErrorRes payload = capturePayload();
        assertThat(payload.code()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getCode());
        assertThat(payload.error()).isEqualTo(GeneralErrorReason.INTERNAL_SERVER_ERROR.getMessage());
    }

    @Test
    @DisplayName("Principal이 없으면 알림을 보내지 않는다")
    void noPrincipalSendsNothing() {
        controller.handleException(new RuntimeException("boom"), null);

        verifyNoInteractions(messagingTemplate);
    }

    private StompErrorRes capturePayload() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSendToUser(eq("user-1"), eq("/queue/errors"), captor.capture());
        assertThat(captor.getValue()).isInstanceOf(StompErrorRes.class);
        return (StompErrorRes) captor.getValue();
    }
}
