package com.umc.devine.domain.notification.service.query;

import com.umc.devine.domain.notification.converter.NotificationConverter;
import com.umc.devine.domain.notification.dto.NotificationResDTO;
import com.umc.devine.domain.notification.entity.Notification;
import com.umc.devine.domain.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationQueryServiceImpl implements NotificationQueryService {

    private final NotificationRepository notificationRepository;

    @Override
    public NotificationResDTO.NotificationList getNotifications(
            Long memberId,
            Boolean unreadOnly,
            Pageable pageable
    ) {
        // 목록은 최신순 고정이다. 요청의 sort를 쿼리에 넘기면 엔티티에 없는 필드에서 쿼리 해석이 실패한다.
        Pageable unsorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        Slice<Notification> notifications = unreadOnly
                ? notificationRepository.findUnreadByReceiverId(memberId, unsorted)
                : notificationRepository.findAllByReceiverId(memberId, unsorted);

        return NotificationConverter.toNotificationList(notifications, pageable.getPageNumber());
    }

    @Override
    public NotificationResDTO.UnreadCount getUnreadCount(Long memberId) {
        long count = notificationRepository.countByReceiverIdAndIsReadFalse(memberId);
        return NotificationConverter.toUnreadCount(count);
    }
}
