package com.umc.devine.domain.report.service.command;

import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.repository.GitRepoUrlRepository;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.report.converter.ReportConverter;
import com.umc.devine.domain.report.dto.ReportReqDTO;
import com.umc.devine.domain.report.dto.ReportResDTO;
import com.umc.devine.domain.report.entity.DevReport;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.report.event.ReportCreatedEvent;
import com.umc.devine.domain.report.event.ReportNotificationEvent;
import com.umc.devine.domain.report.exception.ReportException;
import com.umc.devine.domain.report.exception.code.ReportErrorReason;
import com.umc.devine.domain.report.repository.DevReportRepository;
import com.umc.devine.domain.report.repository.ReportEmbeddingRepository;
import com.umc.devine.domain.techstack.service.command.DevTechstackCommandService;
import com.umc.devine.domain.ticket.enums.CreditSource;
import com.umc.devine.domain.ticket.service.command.ReportCreditCommandService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ReportCommandServiceImpl implements ReportCommandService {

    private final DevReportRepository devReportRepository;
    private final ReportEmbeddingRepository reportEmbeddingRepository;
    private final GitRepoUrlRepository gitRepoUrlRepository;
    private final MemberRepository memberRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final DevTechstackCommandService devTechstackCommandService;
    private final ReportCreditCommandService reportCreditCommandService;

    @Override
    public ReportResDTO.UpdateVisibilityRes updateVisibility(Long memberId, Long reportId, ReportReqDTO.UpdateVisibilityReq request) {
        DevReport report = devReportRepository.findByIdWithMember(reportId)
                .orElseThrow(() -> new ReportException(ReportErrorReason.REPORT_NOT_FOUND));

        validateOwnership(report, memberId);

        report.updateVisibility(request.visibility());

        log.info("Report 공개 범위 수정 memberId: {}, reportId: {}, visibility: {}", memberId, reportId, request.visibility());

        return ReportConverter.toUpdateVisibilityRes(report);
    }

    @Override
    public ReportResDTO.CreateReportRes createReport(Long memberId, ReportReqDTO.CreateReportReq request) {
        GitRepoUrl gitRepoUrl = gitRepoUrlRepository.findByIdWithMember(request.gitRepoId())
                .orElseThrow(() -> new ReportException(ReportErrorReason.GIT_REPO_NOT_FOUND));

        validateGitRepoOwnership(gitRepoUrl, memberId);
        validateReportNotExists(request.gitRepoId());

        Member member = gitRepoUrl.getMember();
        CreditSource creditSource = reportCreditCommandService.useCreditAtomic(member);

        DevReport savedMainReport = saveReportWithDuplicateCheck(ReportConverter.toReport(gitRepoUrl, ReportType.MAIN, creditSource));
        DevReport savedDetailReport = saveReportWithDuplicateCheck(ReportConverter.toReport(gitRepoUrl, ReportType.DETAIL, creditSource));

        eventPublisher.publishEvent(ReportCreatedEvent.builder()
                .mainReportId(savedMainReport.getId())
                .detailReportId(savedDetailReport.getId())
                .gitUrl(gitRepoUrl.getGitUrl())
                .clerkId(gitRepoUrl.getMember().getClerkId())
                .memberId(memberId)
                .build());

        log.info("Report 생성 요청 - memberId: {}, gitRepoId: {}, mainReportId: {}, detailReportId: {}",
                memberId, request.gitRepoId(), savedMainReport.getId(), savedDetailReport.getId());

        return ReportConverter.toCreateReportRes(savedMainReport, savedDetailReport);
    }

    @Override
    @Transactional(noRollbackFor = ReportException.class)
    public void processCallback(ReportReqDTO.CallbackReq request) {
        DevReport mainReport = devReportRepository.findByIdWithMemberForUpdate(request.mainReportId())
                .orElseThrow(() -> new ReportException(ReportErrorReason.REPORT_NOT_FOUND));
        DevReport detailReport = devReportRepository.findByIdWithMemberForUpdate(request.detailReportId())
                .orElseThrow(() -> new ReportException(ReportErrorReason.REPORT_NOT_FOUND));

        validateCallbackReportPair(mainReport, detailReport);

        if (mainReport.getCompletedAt() != null || mainReport.getErrorMessage() != null) {
            log.warn("이미 처리된 리포트에 콜백 재호출 무시 - mainReportId: {}, detailReportId: {}",
                    request.mainReportId(), request.detailReportId());
            return;
        }

        if (mainReport.getGitRepoUrl().getMember().isWithdrawn()) {
            log.warn("탈퇴한 회원의 리포트 콜백 - 결과 폐기, 생성권 미반환 - mainReportId: {}, detailReportId: {}",
                    request.mainReportId(), request.detailReportId());
            return;
        }

        switch (request.status()) {
            case SUCCESS -> handleCallbackSuccess(mainReport, detailReport, request);
            case FAILED -> handleCallbackFailed(mainReport, detailReport, request);
        }
    }

    private void handleCallbackSuccess(DevReport mainReport, DevReport detailReport, ReportReqDTO.CallbackReq request) {
        Member member = mainReport.getGitRepoUrl().getMember();
        try {
            if (request.content() == null || request.content().isNull()) {
                log.warn("리포트 content가 비어있음 - mainReportId: {}, detailReportId: {}",
                        request.mainReportId(), request.detailReportId());
                throw new ReportException(ReportErrorReason.INVALID_JSON_FORMAT);
            }

            var mainContent = request.content().get("main");
            var detailContent = request.content().get("detail");

            if (mainContent == null || mainContent.isNull()) {
                log.warn("메인 리포트 content가 비어있음 - mainReportId: {}", request.mainReportId());
                throw new ReportException(ReportErrorReason.INVALID_JSON_FORMAT);
            }
            if (detailContent == null || detailContent.isNull()) {
                log.warn("상세 리포트 content가 비어있음 - detailReportId: {}", request.detailReportId());
                throw new ReportException(ReportErrorReason.INVALID_JSON_FORMAT);
            }

            mainReport.completeReport(mainContent.toString());
            detailReport.completeReport(detailContent.toString());

            try {
                devTechstackCommandService.saveAutoTechstacks(member, request.techstacks());
            } catch (Exception e) {
                log.error("기술스택 저장 실패 (리포트는 정상 완료) - mainReportId: {}, memberId: {}",
                        mainReport.getId(), member.getId(), e);
            }

            log.info("리포트 생성 완료 - mainReportId: {}, detailReportId: {}", request.mainReportId(), request.detailReportId());

            publishReportNotificationEvent(member.getId(), mainReport.getId(), mainReport.getGitRepoUrl().getGitUrl(), true);
        } catch (Exception e) {
            mainReport.failReport(e.getMessage());
            detailReport.failReport(e.getMessage());
            reportCreditCommandService.refundCreditInCurrentTransaction(member, mainReport.getCreditSource());
            publishReportNotificationEvent(member.getId(), mainReport.getId(), mainReport.getGitRepoUrl().getGitUrl(), false);

            if (e instanceof ReportException re) throw re;
            throw new ReportException(ReportErrorReason.REPORT_GENERATION_FAILED);
        }
    }

    private void handleCallbackFailed(DevReport mainReport, DevReport detailReport, ReportReqDTO.CallbackReq request) {
        mainReport.failReport(request.errorMessage());
        detailReport.failReport(request.errorMessage());
        log.warn("리포트 생성 실패 - mainReportId: {}, detailReportId: {}, error: {}",
                request.mainReportId(), request.detailReportId(), request.errorMessage());

        Member member = mainReport.getGitRepoUrl().getMember();
        reportCreditCommandService.refundCreditInCurrentTransaction(member, mainReport.getCreditSource());
        publishReportNotificationEvent(member.getId(), mainReport.getId(), mainReport.getGitRepoUrl().getGitUrl(), false);
    }

    @Override
    public void handleReportDispatchFailed(Long mainReportId, Long detailReportId, Long memberId, String gitUrl, String reason) {
        log.error("리포트 생성 요청 전송 실패 처리 - mainReportId: {}, detailReportId: {}, memberId: {}, reason: {}",
                mainReportId, detailReportId, memberId, reason);

        // 진행 중인 리포트만 삭제한다. 동시 콜백이 이미 완료/실패로 종결한 경우 0건 삭제되고,
        // 이때는 크레딧 환불·실패 알림을 수행하지 않는다 (리포트가 정상 처리되었을 수 있으므로).
        CreditSource creditSource = devReportRepository.findCreditSourceById(mainReportId).orElse(null);
        int deleted = devReportRepository.deleteInProgressByIdIn(List.of(mainReportId, detailReportId));
        if (deleted == 0) {
            log.warn("이미 완료/처리된 리포트 - 삭제·환불·알림 생략, mainReportId: {}, detailReportId: {}",
                    mainReportId, detailReportId);
            return;
        }

        Member member = memberRepository.findById(memberId).orElse(null);
        if (member == null) {
            log.error("크레딧 환불 실패 - 회원 없음, memberId: {}, mainReportId: {}", memberId, mainReportId);
        } else {
            reportCreditCommandService.refundCreditInCurrentTransaction(member, creditSource);
        }

        publishReportNotificationEvent(memberId, mainReportId, gitUrl, false);
    }

    @Override
    public void expireStalePendingReport(Long mainReportId, LocalDateTime createdBefore) {
        DevReport mainReport = devReportRepository.findByIdWithMemberForUpdate(mainReportId).orElse(null);
        if (mainReport == null || !mainReport.isInProgress() || !mainReport.getCreatedAt().isBefore(createdBefore)) {
            log.info("이미 종결된 리포트 - 정리 생략, mainReportId: {}", mainReportId);
            return;
        }
        GitRepoUrl gitRepoUrl = mainReport.getGitRepoUrl();
        Member member = gitRepoUrl.getMember();

        // 잠근 MAIN이 진행 중이면 부분 유니크 인덱스 때문에 같은 레포의 새 요청이 없으므로, 진행 중 DETAIL은 같은 요청의 것이다.
        List<Long> pendingIds = devReportRepository.findInProgressIdsByGitRepoUrlId(gitRepoUrl.getId());
        // 동기 경로는 결과 응답과 임베딩 콜백을 동시에 보내 진행 중 리포트에 임베딩이 있을 수 있고, FK에 CASCADE가 없다.
        reportEmbeddingRepository.deleteAllByDevReportIdIn(pendingIds);
        int deleted = devReportRepository.deleteInProgressByIdIn(pendingIds);
        log.warn("콜백 미수신 리포트 삭제 - mainReportId: {}, gitRepoId: {}, count: {}",
                mainReportId, gitRepoUrl.getId(), deleted);

        if (member.isWithdrawn()) {
            log.warn("탈퇴한 회원의 정체 리포트 - 생성권 미반환, 알림 생략, mainReportId: {}", mainReportId);
            return;
        }

        reportCreditCommandService.refundCreditInCurrentTransaction(member, mainReport.getCreditSource());
        publishReportNotificationEvent(member.getId(), mainReportId, gitRepoUrl.getGitUrl(), false);
    }

    private void publishReportNotificationEvent(Long receiverId, Long reportId, String gitUrl, boolean success) {
        eventPublisher.publishEvent(ReportNotificationEvent.builder()
                .receiverId(receiverId)
                .reportId(reportId)
                .gitUrl(gitUrl)
                .success(success)
                .build());
    }

    private void validateOwnership(DevReport report, Long memberId) {
        Long ownerId = report.getGitRepoUrl().getMember().getId();
        if (!ownerId.equals(memberId)) {
            log.warn("리포트 권한 없음 - memberId: {}, reportId: {}, ownerId: {}", memberId, report.getId(), ownerId);
            throw new ReportException(ReportErrorReason.UNAUTHORIZED_ACCESS);
        }
    }

    private void validateGitRepoOwnership(GitRepoUrl gitRepoUrl, Long memberId) {
        Long ownerId = gitRepoUrl.getMember().getId();
        if (!ownerId.equals(memberId)) {
            log.warn("Git 저장소 권한 없음 - memberId: {}, gitRepoId: {}, ownerId: {}", memberId, gitRepoUrl.getId(), ownerId);
            throw new ReportException(ReportErrorReason.UNAUTHORIZED_ACCESS);
        }
    }

    private void validateCallbackReportPair(DevReport mainReport, DevReport detailReport) {
        if (mainReport.getReportType() != ReportType.MAIN
                || detailReport.getReportType() != ReportType.DETAIL
                || !Objects.equals(mainReport.getGitRepoUrl().getId(), detailReport.getGitRepoUrl().getId())) {
            log.warn("리포트 콜백 쌍 불일치 - mainReportId: {}, mainType: {}, detailReportId: {}, detailType: {}",
                    mainReport.getId(), mainReport.getReportType(), detailReport.getId(), detailReport.getReportType());
            throw new ReportException(ReportErrorReason.INVALID_REPORT_PAIR);
        }
    }

    private void validateReportNotExists(Long gitRepoId) {
        if (devReportRepository.existsActiveReportByGitRepoUrlId(gitRepoId)) {
            log.warn("리포트 중복 생성 시도 - gitRepoId: {}", gitRepoId);
            throw new ReportException(ReportErrorReason.REPORT_ALREADY_EXISTS);
        }
    }

    // 동시 요청으로 인한 중복 삽입 처리 (partial unique index 위반 대응)
    private DevReport saveReportWithDuplicateCheck(DevReport report) {
        try {
            return devReportRepository.saveAndFlush(report);
        } catch (DataIntegrityViolationException e) {
            log.warn("리포트 중복 저장 시도 (동시 요청) - gitRepoId: {}, reportType: {}",
                    report.getGitRepoUrl().getId(), report.getReportType());
            throw new ReportException(ReportErrorReason.REPORT_ALREADY_EXISTS);
        }
    }

}
