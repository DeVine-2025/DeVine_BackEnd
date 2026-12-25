package com.umc.devine.global.scheduler;

import com.umc.devine.domain.report.repository.DevReportRepository;
import com.umc.devine.domain.report.service.command.ReportCommandService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReportPendingRecoveryScheduler {

    private final DevReportRepository devReportRepository;
    private final ReportCommandService reportCommandService;

    @Value("${devine.report.pending-timeout-minutes:30}")
    private long pendingTimeoutMinutes;

    @Scheduled(cron = "${devine.report.pending-recovery-cron:0 */10 * * * *}", zone = "Asia/Seoul")
    public void expireStalePendingReports() {
        LocalDateTime createdBefore = LocalDateTime.now().minusMinutes(pendingTimeoutMinutes);
        List<Long> mainReportIds = devReportRepository.findPendingMainReportIdsCreatedBefore(createdBefore);
        if (mainReportIds.isEmpty()) {
            return;
        }

        log.warn("REPORT_STALLED [ReportPendingRecovery] 정체 리포트 정리 시작 - {}건", mainReportIds.size());
        for (Long mainReportId : mainReportIds) {
            try {
                reportCommandService.expireStalePendingReport(mainReportId, createdBefore);
            } catch (Exception e) {
                log.error("[ReportPendingRecovery] 정리 실패 - mainReportId: {}", mainReportId, e);
            }
        }
    }
}
