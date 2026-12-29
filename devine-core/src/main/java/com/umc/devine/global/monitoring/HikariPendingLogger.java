package com.umc.devine.global.monitoring;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;

// 커넥션을 기다리는 스레드가 있을 때만 한 줄 남긴다. CloudWatch 지표 필터(HIKARI_PENDING)가 세서 고갈이 이어지면 알린다
@Slf4j
@Component
@RequiredArgsConstructor
public class HikariPendingLogger {

    private final DataSource dataSource;

    @Scheduled(fixedDelayString = "${devine.monitoring.hikari-pending-interval-ms:60000}")
    public void logIfPending() {
        HikariPoolMXBean pool = pool();
        if (pool == null) {
            return;
        }
        int pending = pool.getThreadsAwaitingConnection();
        if (pending > 0) {
            log.warn("HIKARI_PENDING pending: {}, active: {}, total: {}",
                    pending, pool.getActiveConnections(), pool.getTotalConnections());
        }
    }

    private HikariPoolMXBean pool() {
        try {
            if (!dataSource.isWrapperFor(HikariDataSource.class)) {
                return null;
            }
            return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        } catch (SQLException e) {
            return null;
        }
    }
}
