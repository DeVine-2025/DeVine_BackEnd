package com.umc.devine.domain.chat.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public class ChatResDTO {

    @Builder
    public record ChatRoomDetail(
            Long roomId,
            OtherMemberInfo otherMember,
            String lastMessage,
            LocalDateTime lastMessageAt,
            long unreadCount,
            boolean canSend
    ) {}

    @Builder
    public record OtherMemberInfo(
            String clerkId,
            String nickname,
            String image,
            String mainType,
            boolean withdrawn
    ) {}

    @Builder
    public record ChatMessageDetail(
            Long messageId,
            String senderClerkId,
            String senderNickname,
            String senderImage,
            String content,
            Boolean isRead,
            LocalDateTime createdAt,
            boolean senderWithdrawn
    ) {}

    @Builder
    public record ChatRoomInfo(
            Long roomId,
            OtherMemberInfo otherMember
    ) {}

    @Builder
    public record ChatRoomList(
            List<ChatRoomDetail> rooms
    ) {}

    @Builder
    public record MessageList(
            List<ChatMessageDetail> messages,
            Boolean hasNext,
            Integer currentPage,
            boolean canSend
    ) {}

    @Builder
    public record UnreadRoomCount(
            long unreadRoomCount
    ) {}

    @Builder
    public record ReadResult(
            long unreadRoomCount
    ) {}

    /**
     * /user/queue/errors 로 보내는 STOMP 오류 알림. 정해진 에러 코드·메시지만 담는다.
     * errors 는 검증 실패일 때만 필드별 안내를 담는다.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StompError(
            String code,
            String error,
            Map<String, String> errors
    ) {}
}
