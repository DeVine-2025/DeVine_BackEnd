package com.umc.devine.domain.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.chat.entity.ChatMessage;
import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.chat.repository.ChatMessageRepository;
import com.umc.devine.domain.chat.repository.ChatRoomRepository;
import com.umc.devine.domain.chat.service.command.ChatCommandService;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;

/**
 * 읽음 처리(markAsRead)가 실제로 읽은 메시지가 있을 때만, 그리고 트랜잭션이 커밋된 뒤에만 상대에게 읽음 이벤트를 발행하는지 검증한다.
 * IntegrationTestSupport의 @Transactional은 테스트 끝에 롤백되어 커밋 후 콜백이 실행되지 않으므로 NOT_SUPPORTED로 끄고,
 * TransactionTemplate으로 직접 커밋/롤백한다. 데이터가 커밋되므로 테스트마다 직접 지운다.
 * Redis 발행(convertAndSend)은 실제로 보내되 호출 시점을 기록해, 커밋보다 먼저 발행되면 실패한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ChatReadEventAfterCommitTest extends IntegrationTestSupport {

    private static final String COMMITTED = "커밋 완료";
    private static final String PUBLISHED = "읽음 이벤트 발행";

    @Autowired private ChatCommandService chatCommandService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private ChatRoomRepository chatRoomRepository;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ObjectMapper objectMapper;

    @MockitoSpyBean private StringRedisTemplate redisTemplate;

    @Value("${redis.channel.chat-prefix}")
    private String chatChannelPrefix;

    private final List<String> timeline = new ArrayList<>();
    private final List<Object> publishedPayloads = new ArrayList<>();

    private Member reader;
    private Member sender;
    private ChatRoom room;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Member first = memberRepository.save(Member.builder()
                .clerkId("clerk_read_evt_a_" + suffix).nickname("rea" + suffix)
                .mainType(MemberMainType.PM).used(MemberStatus.ACTIVE).build());
        Member second = memberRepository.save(Member.builder()
                .clerkId("clerk_read_evt_b_" + suffix).nickname("reb" + suffix)
                .mainType(MemberMainType.DEVELOPER).used(MemberStatus.ACTIVE).build());
        room = chatRoomRepository.save(ChatRoom.builder().member1(first).member2(second).build());
        reader = first;
        sender = second;

        willAnswer(invocation -> {
            timeline.add(PUBLISHED);
            publishedPayloads.add(invocation.getArgument(1));
            return invocation.callRealMethod();
        }).given(redisTemplate).convertAndSend(startsWith(chatChannelPrefix), any());
    }

    @AfterEach
    void tearDown() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            chatMessageRepository.deleteAllBySender(reader);
            chatMessageRepository.deleteAllBySender(sender);
        });
        chatRoomRepository.deleteById(room.getId());
        memberRepository.deleteAllById(List.of(reader.getId(), sender.getId()));
    }

    @Test
    @DisplayName("상대의 안 읽은 메시지를 읽으면, 커밋된 뒤에 상대 채널로 읽음 이벤트를 한 번 발행한다")
    void publishesReadEventAfterCommit() throws Exception {
        ChatMessage unread = saveMessage(sender, "안 읽은 메시지");

        markAsReadAndCommit();

        assertThat(timeline).containsExactly(COMMITTED, PUBLISHED);
        then(redisTemplate).should().convertAndSend(chatChannelPrefix + sender.getId(), publishedPayloads.get(0));

        JsonNode payload = objectMapper.readTree((String) publishedPayloads.get(0));
        assertThat(payload.get("eventType").asText()).isEqualTo("CHAT_READ");
        assertThat(payload.get("receiverId").asLong()).isEqualTo(sender.getId());
        assertThat(payload.get("data").get("roomId").asLong()).isEqualTo(room.getId());
        assertThat(payload.get("data").get("readerClerkId").asText()).isEqualTo(reader.getClerkId());

        assertThat(chatMessageRepository.findById(unread.getId()).orElseThrow().getIsRead()).isTrue();
    }

    @Test
    @DisplayName("롤백되면 읽음 처리도 되돌려지고 읽음 이벤트를 발행하지 않는다")
    void noEventOnRollback() {
        ChatMessage unread = saveMessage(sender, "안 읽은 메시지");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            chatCommandService.markAsRead(reader.getId(), room.getId());
            status.setRollbackOnly();
        });

        assertThat(timeline).isEmpty();
        then(redisTemplate).should(never()).convertAndSend(startsWith(chatChannelPrefix), any());
        assertThat(chatMessageRepository.findById(unread.getId()).orElseThrow().getIsRead()).isFalse();
    }

    @Test
    @DisplayName("읽음 처리할 상대 메시지가 없으면(내 메시지만 있으면) 커밋돼도 읽음 이벤트를 발행하지 않는다")
    void noEventWhenNothingToMark() {
        ChatMessage mine = saveMessage(reader, "내가 보낸 메시지");

        markAsReadAndCommit();

        assertThat(timeline).containsExactly(COMMITTED);
        then(redisTemplate).should(never()).convertAndSend(startsWith(chatChannelPrefix), any());
        assertThat(chatMessageRepository.findById(mine.getId()).orElseThrow().getIsRead()).isFalse();
    }

    @Test
    @DisplayName("이미 모두 읽은 방을 다시 읽음 처리하면 읽음 이벤트를 다시 발행하지 않는다")
    void noEventWhenAlreadyRead() {
        saveMessage(sender, "안 읽은 메시지");
        markAsReadAndCommit();
        assertThat(timeline).containsExactly(COMMITTED, PUBLISHED);

        timeline.clear();
        markAsReadAndCommit();

        assertThat(timeline).containsExactly(COMMITTED);
        then(redisTemplate).should().convertAndSend(startsWith(chatChannelPrefix), any());
    }

    private void markAsReadAndCommit() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // 서비스의 커밋 후 콜백(LOWEST_PRECEDENCE)보다 먼저 불려 DB 커밋이 끝난 시점을 기록한다.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public int getOrder() {
                    return Ordered.HIGHEST_PRECEDENCE;
                }

                @Override
                public void afterCommit() {
                    timeline.add(COMMITTED);
                }
            });
            chatCommandService.markAsRead(reader.getId(), room.getId());
        });
    }

    private ChatMessage saveMessage(Member from, String content) {
        return chatMessageRepository.save(
                ChatMessage.builder().chatRoom(room).sender(from).content(content).build());
    }
}
