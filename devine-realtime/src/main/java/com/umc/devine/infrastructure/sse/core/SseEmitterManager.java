package com.umc.devine.infrastructure.sse.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
@Slf4j
public class SseEmitterManager {

    private static final long IMMEDIATE_TIMEOUT = 0L;

    // SseEmitter 객체 관리 맵
    private final Map<Long, SseEmitter> emitters = new ConcurrentHashMap<>();

    // 애플리케이션 종료를 위한 플래그 (true가 되면 새로운 SSE 연결을 받지 않음)
    private final AtomicBoolean isShuttingDown = new AtomicBoolean(false);

    private final ObjectMapper objectMapper;

    @Value("${sse.timeout}")
    private long sseTimeout;

    /**
     * 새로운 SSE 연결 생성
     * 기존 연결이 있으면 새 연결로 교체 후 기존 연결 종료
     * (순서 중요: 새 emitter 등록 -> 콜백 설정 -> 기존 emitter 종료)
     */
    public SseEmitter create(Long memberId) {
        // 레이스 컨디션 방지: isShuttingDown이 true이면 새로운 연결 요청을 받지 않음
        if (isShuttingDown.get()) {
            log.warn("서버 종료 중 SSE 연결 시도 거부 - memberId: {}", memberId);
            SseEmitter emitter = new SseEmitter(IMMEDIATE_TIMEOUT);
            emitter.complete();
            return emitter;
        }

        // 1. 기존 emitter 백업
        SseEmitter oldEmitter = emitters.get(memberId);

        // 2. 새 emitter 생성 및 등록 (기존 emitter의 onCompletion보다 먼저 등록)
        SseEmitter newEmitter = new SseEmitter(sseTimeout);
        emitters.put(memberId, newEmitter);

        // 3. 새 emitter에 콜백 설정
        setupCallbacks(memberId, newEmitter);

        // 4. 기존 emitter 종료 (onCompletion이 호출되어도 이미 새 emitter로 덮어씀)
        if (oldEmitter != null) {
            try {
                oldEmitter.complete();
            } catch (Exception e) {
                log.debug("기존 SSE 연결 종료 중 예외 (무시) - memberId: {}", memberId);
            }
            log.debug("기존 SSE 연결 종료 - memberId: {}", memberId);
        }

        // 5. 연결 성공 이벤트 전송
        sendConnectEvent(memberId);

        log.info("SSE 연결 생성 - memberId: {}, 총 연결 수: {}", memberId, emitters.size());
        return newEmitter;
    }

    /**
     * 클라이언트에게 이벤트 전송
     */
    public void sendToClient(Long memberId, String eventName, Object data) {
        SseEmitter emitter = emitters.get(memberId);
        if (emitter == null) {
            log.debug("SSE 연결 없음 - memberId: {}", memberId);
            return;
        }

        send(memberId, emitter, null, eventName, data);
    }

    /**
     * Last-Event-ID를 포함한 이벤트 전송 (재연결 시 사용)
     */
    public void sendWithId(Long memberId, String eventId, String eventName, Object data) {
        SseEmitter emitter = emitters.get(memberId);
        if (emitter == null) {
            return;
        }

        send(memberId, emitter, eventId, eventName, data);
    }

    /**
     * 연결 여부 확인
     */
    public boolean isConnected(Long memberId) {
        return emitters.containsKey(memberId);
    }

    /**
     * 현재 연결 수 반환
     */
    public int getConnectionCount() {
        return emitters.size();
    }

    /**
     * 모든 연결에 하트비트 전송
     * ConcurrentHashMap.forEach를 사용하여 동시성 안전하게 순회
     */
    public void sendHeartbeatToAll() {
        emitters.forEach((memberId, emitter) -> send(memberId, emitter, null,
                SseEventType.HEARTBEAT.getEventName(), Map.of("timestamp", System.currentTimeMillis())));
    }

    /**
     * 모든 연결에 커스텀 이벤트 브로드캐스트
     * ConcurrentHashMap.forEach를 사용하여 동시성 안전하게 순회
     * @return 전송 성공한 연결 수
     */
    public int broadcast(String eventName, Object data) {
        int[] successCount = {0};
        int totalCount = emitters.size();

        emitters.forEach((memberId, emitter) -> {
            if (send(memberId, emitter, null, eventName, data)) {
                successCount[0]++;
            }
        });

        log.info("브로드캐스트 완료 - eventName: {}, 성공: {}/{}", eventName, successCount[0], totalCount);
        return successCount[0];
    }

    /**
     * 점검 모드 전환 시 모든 SSE 연결 정리
     * 클라이언트에 점검 이벤트를 보낸 뒤 연결을 완료 처리한다. 종료(shutdown)와 달리
     * 새 연결 차단 플래그는 세우지 않는다 — 신규 연결 차단은 점검 필터가 담당한다.
     * @return 정리한 연결 수
     */
    public int disconnectAllForMaintenance() {
        int count = emitters.size();
        emitters.forEach((memberId, emitter) -> {
            try {
                emitter.send(SseEmitter.event()
                        .name(SseEventType.MAINTENANCE.getEventName())
                        .data("maintenance"));
            } catch (IOException e) {
                // 입출력 오류로 끊긴 연결은 컨테이너가 정리하므로 완료 처리하지 않는다.
                log.debug("점검 종료 메시지 전송 실패 - memberId: {}", memberId);
                return;
            } catch (IllegalStateException e) {
                log.debug("점검 종료 메시지 전송 실패 - memberId: {}", memberId);
            }
            // 맵에서 지운 뒤에도 스트림이 열린 채 남지 않도록 전송 성공 여부와 무관하게 완료한다.
            emitter.complete();
        });
        emitters.clear();
        log.info("점검 모드 전환으로 SSE 연결 {}건을 종료했습니다.", count);
        return count;
    }

    /**
     * 애플리케이션 종료 시 모든 SSE 연결 정리
     * Spring 컨테이너가 종료될 때 @PreDestroy 어노테이션에 의해 자동으로 호출됨
     */
    @PreDestroy
    public void shutdown() {
        // 1. 새로운 연결 요청을 차단하기 위해 플래그를 true로 설정
        isShuttingDown.set(true);
        log.info("애플리케이션 종료 절차 시작. 모든 SSE 연결을 종료합니다. 현재 연결 수: {}", emitters.size());

        // 2. 현재 활성화된 모든 Emitter에 대해 종료 이벤트를 전송
        emitters.forEach((memberId, emitter) -> {
            try {
                // 클라이언트에게 서버가 종료됨을 알리는 이벤트를 전송.
                emitter.send(SseEmitter.event()
                        .name(SseEventType.SHUTDOWN.getEventName())
                        .data("server shutdown"));
            } catch (IOException e) {
                // 입출력 오류로 끊긴 연결은 컨테이너가 정리하므로 완료 처리하지 않는다.
                log.warn("SSE 종료 메시지 전송 실패 - memberId: {}", memberId);
                return;
            } catch (IllegalStateException e) {
                log.warn("SSE 종료 메시지 전송 실패 - memberId: {}", memberId);
            }
            // Emitter 연결을 정상적으로 완료 처리. 전송 성공 여부와 무관하게 스트림을 닫는다.
            emitter.complete();
        });

        // 3. 모든 Emitter 객체를 맵에서 제거
        emitters.clear();
        log.info("모든 SSE 연결이 성공적으로 종료되었습니다.");
    }

    /**
     * SSE Emitter 콜백 설정
     * 정확한 emitter 인스턴스만 제거하여 동시 연결 시 새 연결이 제거되는 것을 방지
     */
    private void setupCallbacks(Long memberId, SseEmitter emitter) {
        Runnable cleanup = () -> removeEmitterIfMatch(memberId, emitter); // 공통 정리 로직: 정확한 인스턴스만 제거

        emitter.onCompletion(() -> {
            log.debug("SSE 연결 완료 - memberId: {}", memberId);
            cleanup.run();
        });

        emitter.onTimeout(() -> {
            log.info("SSE 타임아웃 - memberId: {}", memberId);
            cleanup.run();
            // 여기서 완료하지 않으면 Spring이 AsyncRequestTimeoutException으로 재디스패치해
            // 이미 시작된 스트림에 오류 응답을 쓰려다 실패한다. 타임아웃은 정상 종료로 끝낸다.
            emitter.complete();
        });

        emitter.onError(e -> {
            log.warn("SSE 에러 - memberId: {}, error: {}", memberId, e.getMessage());
            cleanup.run();
        });
    }

    private void sendConnectEvent(Long memberId) {
        sendToClient(memberId, SseEventType.CONNECT.getEventName(), Map.of(
                "message", "connected",
                "timestamp", System.currentTimeMillis()
        ));
    }

    /**
     * 이벤트 하나를 전송하고, 실패하면 실패 종류에 맞게 연결을 정리한다.
     *
     * <p>데이터는 스트림에 쓰기 전에 미리 직렬화한다. Spring에 객체를 넘기면 "event:..\ndata:"까지
     * 쓴 뒤에 직렬화가 실패해, 끝나지 않은 프레임에 다음 이벤트가 이어 붙어 함께 깨진다.
     * 미리 직렬화하면 실패한 이벤트만 버리고 살아 있는 연결은 그대로 둘 수 있다.
     *
     * <p>전송 단계의 실패는 연결을 맵에서 지운다. SseEmitter.send는 이미 완료된 emitter에는 원인 없는
     * IllegalStateException을, 입출력 오류가 아닌 전송 실패에는 원인을 감싼 IllegalStateException을 던진다.
     * 뒤의 경우 스트림이 열린 채 어디까지 쓰였는지 알 수 없으므로, 맵에서만 지워 이벤트가 끊긴 채
     * 방치되지 않도록 연결을 닫아 클라이언트가 재연결하게 한다.
     *
     * @return 전송 성공 여부
     */
    private boolean send(Long memberId, SseEmitter emitter, String eventId, String eventName, Object data) {
        String payload;
        try {
            payload = data instanceof String text ? text : objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            log.error("SSE 이벤트 직렬화 실패 (이벤트만 버리고 연결 유지) - memberId: {}, eventName: {}",
                    memberId, eventName, e);
            return false;
        }

        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                    .name(eventName)
                    .data(payload);
            if (eventId != null) {
                builder.id(eventId);
            }
            emitter.send(builder);
            return true;
        } catch (IOException e) {
            log.debug("SSE 전송 실패 - memberId: {}, eventName: {}, error: {}", memberId, eventName, e.getMessage());
            removeEmitterIfMatch(memberId, emitter);
        } catch (IllegalStateException e) {
            removeEmitterIfMatch(memberId, emitter);
            if (e.getCause() == null) {
                log.debug("이미 완료된 SSE 연결 정리 - memberId: {}, eventName: {}", memberId, eventName);
            } else {
                log.error("SSE 전송 실패로 연결 종료 - memberId: {}, eventName: {}", memberId, eventName, e.getCause());
                emitter.complete();
            }
        }
        return false;
    }

    /**
     * 정확한 emitter 인스턴스가 일치할 때만 제거
     * 새 연결로 교체된 경우 기존 연결의 콜백이 새 연결을 제거하는 것을 방지
     */
    private void removeEmitterIfMatch(Long memberId, SseEmitter emitter) {
        emitters.remove(memberId, emitter);
    }
}
