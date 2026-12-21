package com.umc.devine.domain.notification.controller;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.notification.converter.NotificationConverter;
import com.umc.devine.domain.notification.entity.Notification;
import com.umc.devine.domain.notification.enums.NotificationType;
import com.umc.devine.domain.notification.repository.NotificationRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 알림 읽음 처리를 검증한다.
 * 다른 회원의 알림 ID로 읽음 처리할 수 없어야 하고, 전체 읽음은 본인의 안 읽은 알림만 바꿔야 한다.
 */
class NotificationReadControllerTest extends ControllerIntegrationTestSupport {

    private static final String READ_URL = "/api/v1/notifications/{notificationId}/read";
    private static final String READ_ALL_URL = "/api/v1/notifications/read-all";

    @Autowired private MemberRepository memberRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private EntityManager entityManager;

    private Member me;
    private Member other;
    private Authentication myAuth;

    @BeforeEach
    void setUp() {
        me = saveMember("clerk_noti_read_me", "notireadme");
        other = saveMember("clerk_noti_read_other", "notireadother");
        myAuth = new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(me.getClerkId(), null, null, null), null, List.of());
    }

    private Member saveMember(String clerkId, String nickname) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(MemberMainType.DEVELOPER).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private Notification saveNotification(Member receiver, boolean read) {
        Notification notification = NotificationConverter.toNotification(
                NotificationType.REPORT_COMPLETED, receiver, null, "리포트 생성이 완료되었습니다.", null);
        if (read) {
            notification.markAsRead();
        }
        return notificationRepository.saveAndFlush(notification);
    }

    private Notification reload(Notification notification) {
        entityManager.flush();
        entityManager.clear();
        return notificationRepository.findById(notification.getId()).orElseThrow();
    }

    @Test
    @DisplayName("읽음: 본인 알림은 읽음 처리되고 읽은 시각이 기록된다")
    void markAsRead_own_marksRead() throws Exception {
        Notification notification = saveNotification(me, false);

        mockMvc.perform(patch(READ_URL, notification.getId()).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("NOTIFICATION200_2"));

        Notification reloaded = reload(notification);
        assertThat(reloaded.getIsRead()).isTrue();
        assertThat(reloaded.getReadAt()).isNotNull();
    }

    @Test
    @DisplayName("읽음: 다른 회원의 알림은 403이고 읽지 않은 상태로 남는다")
    void markAsRead_othersNotification_returns403() throws Exception {
        Notification othersNotification = saveNotification(other, false);

        mockMvc.perform(patch(READ_URL, othersNotification.getId()).with(authentication(myAuth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOTIFICATION403_1"));

        Notification reloaded = reload(othersNotification);
        assertThat(reloaded.getIsRead()).isFalse();
        assertThat(reloaded.getReadAt()).isNull();
    }

    @Test
    @DisplayName("읽음: 없는 알림이면 404다")
    void markAsRead_unknownId_returns404() throws Exception {
        mockMvc.perform(patch(READ_URL, Long.MAX_VALUE).with(authentication(myAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION404_1"));
    }

    @Test
    @DisplayName("전체 읽음: 본인의 안 읽은 알림만 처리해 그 건수를 돌려주고, 다른 회원 알림은 그대로 둔다")
    void markAllAsRead_marksOnlyOwnUnread() throws Exception {
        Notification unread1 = saveNotification(me, false);
        Notification unread2 = saveNotification(me, false);
        saveNotification(me, true);
        Notification othersUnread = saveNotification(other, false);

        mockMvc.perform(patch(READ_ALL_URL).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("NOTIFICATION200_3"))
                .andExpect(jsonPath("$.result.markedCount").value(2));

        assertThat(reload(unread1).getIsRead()).isTrue();
        assertThat(reload(unread2).getIsRead()).isTrue();
        assertThat(notificationRepository.countByReceiverIdAndIsReadFalse(me.getId())).isZero();

        Notification othersReloaded = reload(othersUnread);
        assertThat(othersReloaded.getIsRead()).isFalse();
        assertThat(othersReloaded.getReadAt()).isNull();
    }
}
