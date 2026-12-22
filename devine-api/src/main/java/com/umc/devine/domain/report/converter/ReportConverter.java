package com.umc.devine.domain.report.converter;

import com.fasterxml.jackson.databind.JsonNode;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.report.dto.ReportResDTO;
import com.umc.devine.domain.report.entity.DevReport;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.report.enums.ReportVisibility;
import com.umc.devine.domain.ticket.enums.CreditSource;
import com.umc.devine.global.util.GitUrlParser;

import java.util.List;

public class ReportConverter {

    private static final String REPORT_GENERATION_REQUESTED_MESSAGE = "리포트 생성 요청이 접수되었습니다.";

    public static DevReport toReport(GitRepoUrl gitRepoUrl, ReportType reportType, CreditSource creditSource) {
        return DevReport.builder()
                .gitRepoUrl(gitRepoUrl)
                .reportType(reportType)
                .creditSource(creditSource)
                .visibility(ReportVisibility.PUBLIC)
                .build();
    }

    public static ReportResDTO.ReportRes toReportRes(DevReport report, JsonNode contentJson) {
        return ReportResDTO.ReportRes.builder()
                .reportId(report.getId())
                .gitRepoId(report.getGitRepoUrl().getId())
                .gitRepoUrl(report.getGitRepoUrl().getGitUrl())
                .reportType(report.getReportType())
                .visibility(report.getVisibility())
                .content(contentJson)
                .errorMessage(report.getErrorMessage())
                .completedAt(report.getCompletedAt())
                .createdAt(report.getCreatedAt())
                .build();
    }

    public static ReportResDTO.UpdateVisibilityRes toUpdateVisibilityRes(DevReport report) {
        return ReportResDTO.UpdateVisibilityRes.builder()
                .reportId(report.getId())
                .visibility(report.getVisibility())
                .build();
    }

    public static ReportResDTO.CreateReportRes toCreateReportRes(DevReport mainReport, DevReport detailReport) {
        return ReportResDTO.CreateReportRes.builder()
                .mainReportId(mainReport.getId())
                .detailReportId(detailReport.getId())
                .gitRepoId(mainReport.getGitRepoUrl().getId())
                .message(REPORT_GENERATION_REQUESTED_MESSAGE)
                .build();
    }

    public static ReportResDTO.CreateReportSyncRes toCreateReportSyncRes(
            DevReport mainReport,
            DevReport detailReport,
            JsonNode mainContent,
            JsonNode detailContent
    ) {
        return ReportResDTO.CreateReportSyncRes.builder()
                .mainReport(toReportRes(mainReport, mainContent))
                .detailReport(toReportRes(detailReport, detailContent))
                .build();
    }

    public static ReportResDTO.ReportSummaryDTO toReportSummaryDTO(DevReport report) {
        GitRepoUrl gitRepoUrl = report.getGitRepoUrl();
        return ReportResDTO.ReportSummaryDTO.builder()
                .reportId(report.getId())
                .gitRepoId(gitRepoUrl.getId())
                .reportType(report.getReportType())
                .visibility(report.getVisibility())
                .repoName(GitUrlParser.extractRepoName(gitRepoUrl.getGitUrl()))
                .repoDescription(gitRepoUrl.getGitDescription())
                .createdAt(report.getCreatedAt())
                .build();
    }

    public static ReportResDTO.ReportSummaryListDTO toReportSummaryListDTO(List<DevReport> reports) {
        List<ReportResDTO.ReportSummaryDTO> summaryList = reports.stream()
                .map(ReportConverter::toReportSummaryDTO)
                .toList();
        return ReportResDTO.ReportSummaryListDTO.builder()
                .reports(summaryList)
                .build();
    }
}
