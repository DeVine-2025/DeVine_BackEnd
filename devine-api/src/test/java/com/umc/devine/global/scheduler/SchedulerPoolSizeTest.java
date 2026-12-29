package com.umc.devine.global.scheduler;

import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulerPoolSizeTest extends IntegrationTestSupport {

    @Autowired
    private ThreadPoolTaskScheduler taskScheduler;

    @Test
    @DisplayName("DB를 쓰는 스케줄 작업 둘이 커넥션을 기다려도 커넥션 대기 감시가 돌 수 있게 스레드를 4개 둔다")
    void poolSizeLeavesRoomForMonitor() {
        assertThat(taskScheduler.getPoolSize()).isEqualTo(4);
    }
}
