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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 알림 목록은 최신순으로 고정이며 요청의 sort 파라미터를 쿼리에 넘기지 않는다.
 * 넘기면 엔티티에 없는 필드에서 쿼리 해석이 실패해 500이 된다.
 */
class NotificationListSortControllerTest extends ControllerIntegrationTestSupport {

    private static final String URL = "/api/v1/notifications";

    @Autowired private MemberRepository memberRepository;
    @Autowired private NotificationRepository notificationRepository;

    private Authentication auth;
    private Notification older;
    private Notification newer;

    @BeforeEach
    void setUp() {
        Member receiver = memberRepository.save(Member.builder()
                .clerkId("clerk_sort_noti").name("sortnoti").nickname("sortnoti")
                .mainType(MemberMainType.DEVELOPER).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
        auth = new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(receiver.getClerkId(), null, null, null), null, List.of());

        older = notificationRepository.saveAndFlush(NotificationConverter.toNotification(
                NotificationType.REPORT_COMPLETED, receiver, null, "먼저 온 알림", null));
        newer = notificationRepository.saveAndFlush(NotificationConverter.toNotification(
                NotificationType.REPORT_COMPLETED, receiver, null, "나중에 온 알림", null));
    }

    @Test
    @DisplayName("존재하지 않는 정렬 필드를 보내도 500이 아니라 목록을 최신순으로 응답한다")
    void unknownSortField_isIgnored() throws Exception {
        for (String unreadOnly : List.of("false", "true")) {
            mockMvc.perform(get(URL).with(authentication(auth))
                            .param("unreadOnly", unreadOnly).param("sort", "foo"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.notifications.length()").value(2))
                    .andExpect(jsonPath("$.result.notifications[0].id").value(newer.getId()))
                    .andExpect(jsonPath("$.result.notifications[1].id").value(older.getId()));
        }
    }

    @Test
    @DisplayName("정렬 파라미터가 있어도 page·size는 그대로 적용된다")
    void pagingStillApplies() throws Exception {
        mockMvc.perform(get(URL).with(authentication(auth))
                        .param("page", "1").param("size", "1").param("sort", "foo,desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.notifications.length()").value(1))
                .andExpect(jsonPath("$.result.notifications[0].id").value(older.getId()))
                .andExpect(jsonPath("$.result.currentPage").value(1))
                .andExpect(jsonPath("$.result.hasNext").value(false));
    }
}
