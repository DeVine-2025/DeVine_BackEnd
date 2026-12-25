package com.umc.devine.global.monitoring;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

@ExtendWith(OutputCaptureExtension.class)
class HikariPendingLoggerTest {

    private HikariPendingLogger loggerWithPending(int pending) throws Exception {
        HikariPoolMXBean pool = mock(HikariPoolMXBean.class);
        given(pool.getThreadsAwaitingConnection()).willReturn(pending);
        given(pool.getActiveConnections()).willReturn(10);
        given(pool.getTotalConnections()).willReturn(10);
        HikariDataSource hikari = mock(HikariDataSource.class);
        given(hikari.getHikariPoolMXBean()).willReturn(pool);
        DataSource dataSource = mock(DataSource.class);
        given(dataSource.isWrapperFor(HikariDataSource.class)).willReturn(true);
        given(dataSource.unwrap(HikariDataSource.class)).willReturn(hikari);
        return new HikariPendingLogger(dataSource);
    }

    @Test
    @DisplayName("커넥션을 기다리는 스레드가 있으면 HIKARI_PENDING 한 줄을 남긴다")
    void logsWhenPending(CapturedOutput output) throws Exception {
        loggerWithPending(3).logIfPending();

        assertThat(output.getOut()).contains("HIKARI_PENDING pending: 3, active: 10, total: 10");
    }

    @Test
    @DisplayName("기다리는 스레드가 없으면 아무것도 남기지 않는다")
    void silentWhenNoPending(CapturedOutput output) throws Exception {
        loggerWithPending(0).logIfPending();

        assertThat(output.getOut()).doesNotContain("HIKARI_PENDING");
    }

    @Test
    @DisplayName("Hikari가 아닌 DataSource면 조용히 넘어간다")
    void skipsNonHikariDataSource(CapturedOutput output) throws Exception {
        DataSource dataSource = mock(DataSource.class);
        given(dataSource.isWrapperFor(HikariDataSource.class)).willReturn(false);

        new HikariPendingLogger(dataSource).logIfPending();

        assertThat(output.getOut()).doesNotContain("HIKARI_PENDING");
    }
}
