package com.umc.devine.infrastructure.sse.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 이미 완료된 emitter가 아직 맵에 남아 있을 때(완료 콜백이 돌기 전) 전송해도
 * IllegalStateException이 호출부로 전파되지 않고 해당 연결만 정리되는지 검증한다.
 */
class SseEmitterManagerTest {

    private static final Long COMPLETED_MEMBER = 1L;
    private static final Long ALIVE_MEMBER = 2L;

    private SseEmitterManager manager;

    @BeforeEach
    void setUp() {
        manager = new SseEmitterManager(new ObjectMapper());
        ReflectionTestUtils.setField(manager, "sseTimeout", 60_000L);

        SseEmitter completed = manager.create(COMPLETED_MEMBER);
        manager.create(ALIVE_MEMBER);
        // 서블릿 컨테이너 없이 완료하면 onCompletion 콜백이 돌지 않아 맵에 그대로 남는다.
        completed.complete();
        assertThat(manager.isConnected(COMPLETED_MEMBER)).isTrue();
    }

    @Test
    @DisplayName("완료된 emitter로 이벤트를 보내면 예외 없이 해당 연결만 제거한다")
    void sendToClient_completedEmitter() {
        assertThatCode(() -> manager.sendToClient(COMPLETED_MEMBER, "notification", "data"))
                .doesNotThrowAnyException();

        assertThat(manager.isConnected(COMPLETED_MEMBER)).isFalse();
        assertThat(manager.isConnected(ALIVE_MEMBER)).isTrue();
    }

    @Test
    @DisplayName("완료된 emitter로 ID가 있는 이벤트를 보내면 예외 없이 해당 연결만 제거한다")
    void sendWithId_completedEmitter() {
        assertThatCode(() -> manager.sendWithId(COMPLETED_MEMBER, "10", "notification", "data"))
                .doesNotThrowAnyException();

        assertThat(manager.isConnected(COMPLETED_MEMBER)).isFalse();
        assertThat(manager.isConnected(ALIVE_MEMBER)).isTrue();
    }

    @Test
    @DisplayName("하트비트는 완료된 emitter 때문에 중단되지 않고 해당 연결만 제거한다")
    void sendHeartbeatToAll_completedEmitter() {
        assertThatCode(() -> manager.sendHeartbeatToAll()).doesNotThrowAnyException();

        assertThat(manager.isConnected(COMPLETED_MEMBER)).isFalse();
        assertThat(manager.isConnected(ALIVE_MEMBER)).isTrue();
    }

    @Test
    @DisplayName("브로드캐스트는 완료된 emitter를 건너뛰고 나머지 연결에 전송한다")
    void broadcast_completedEmitter() {
        int[] successCount = new int[1];

        assertThatCode(() -> successCount[0] = manager.broadcast("notice", "data")).doesNotThrowAnyException();

        assertThat(successCount[0]).isEqualTo(1);
        assertThat(manager.isConnected(COMPLETED_MEMBER)).isFalse();
        assertThat(manager.isConnected(ALIVE_MEMBER)).isTrue();
    }

    @Test
    @DisplayName("점검 전환 정리는 완료된 emitter가 섞여 있어도 모든 연결을 정리한다")
    void disconnectAllForMaintenance_completedEmitter() {
        int[] count = new int[1];

        assertThatCode(() -> count[0] = manager.disconnectAllForMaintenance()).doesNotThrowAnyException();

        assertThat(count[0]).isEqualTo(2);
        assertThat(manager.getConnectionCount()).isZero();
    }

    @Test
    @DisplayName("종료 정리는 완료된 emitter가 섞여 있어도 모든 연결을 정리한다")
    void shutdown_completedEmitter() {
        assertThatCode(() -> manager.shutdown()).doesNotThrowAnyException();

        assertThat(manager.getConnectionCount()).isZero();
    }
}
