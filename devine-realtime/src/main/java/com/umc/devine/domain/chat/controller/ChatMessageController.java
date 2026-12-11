package com.umc.devine.domain.chat.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.umc.devine.domain.chat.dto.ChatReqDTO;
import com.umc.devine.domain.chat.service.command.ChatCommandService;
import com.umc.devine.global.exception.DomainErrorReason;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import com.umc.devine.infrastructure.chat.auth.ChatPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Controller
@RequiredArgsConstructor
@Slf4j
public class ChatMessageController {

    private final ChatCommandService chatCommandService;
    private final SimpMessagingTemplate messagingTemplate;

    @MessageMapping("/chat/{roomId}/send")
    public void sendMessage(
            @DestinationVariable Long roomId,
            @Valid ChatReqDTO.SendMessageReq request,
            Principal principal
    ) {
        ChatPrincipal chatPrincipal = (ChatPrincipal) principal;
        chatCommandService.sendMessage(chatPrincipal.getMemberId(), roomId, request.content());
    }

    @MessageMapping("/chat/{roomId}/read")
    public void markAsRead(
            @DestinationVariable Long roomId,
            Principal principal
    ) {
        ChatPrincipal chatPrincipal = (ChatPrincipal) principal;
        chatCommandService.markAsRead(chatPrincipal.getMemberId(), roomId);
    }

    @MessageExceptionHandler(DomainException.class)
    public void handleDomainException(DomainException ex, Principal principal) {
        DomainErrorReason reason = ex.getReason();
        log.warn("WebSocket 도메인 예외 - user: {}, code: {}, message: {}",
                username(principal), reason.getCode(), reason.getMessage());
        sendError(principal, StompErrorRes.of(reason, null));
    }

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    public void handleValidation(MethodArgumentNotValidException ex, Principal principal) {
        Map<String, String> errors = new LinkedHashMap<>();
        BindingResult bindingResult = ex.getBindingResult();
        if (bindingResult != null) {
            bindingResult.getFieldErrors().forEach(error ->
                    errors.put(error.getField(), Objects.toString(error.getDefaultMessage(), "")));
        }
        log.warn("WebSocket 검증 실패 - user: {}, errors: {}", username(principal), errors);
        sendError(principal, StompErrorRes.of(GeneralErrorReason.VALID_FAIL, errors));
    }

    @MessageExceptionHandler(Exception.class)
    public void handleException(Exception ex, Principal principal) {
        log.error("WebSocket 메시지 처리 오류 - user: {}", username(principal), ex);
        // 예외 메시지에는 SQL, 제약 이름, 내부 ID 등이 담길 수 있어 알림에는 넣지 않고 위 로그에만 남긴다.
        sendError(principal, StompErrorRes.of(GeneralErrorReason.INTERNAL_SERVER_ERROR, null));
    }

    private void sendError(Principal principal, StompErrorRes payload) {
        if (principal != null) {
            messagingTemplate.convertAndSendToUser(principal.getName(), "/queue/errors", payload);
        }
    }

    private String username(Principal principal) {
        return principal != null ? principal.getName() : "unknown";
    }

    /**
     * /user/queue/errors 로 보내는 오류 알림. 정해진 에러 코드·메시지만 담는다.
     * errors 는 검증 실패일 때만 필드별 안내를 담는다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StompErrorRes(String code, String error, Map<String, String> errors) {

        static StompErrorRes of(DomainErrorReason reason, Map<String, String> errors) {
            return new StompErrorRes(reason.getCode(), reason.getMessage(), errors);
        }
    }
}
