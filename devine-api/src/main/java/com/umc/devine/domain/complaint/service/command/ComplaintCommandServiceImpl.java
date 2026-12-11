package com.umc.devine.domain.complaint.service.command;

import com.umc.devine.domain.member.repository.MemberBlockRepository;
import com.umc.devine.domain.chat.entity.ChatMessage;
import com.umc.devine.domain.chat.entity.ChatRoom;
import com.umc.devine.domain.complaint.dto.ComplaintReqDTO;
import com.umc.devine.domain.complaint.dto.ComplaintResDTO;
import com.umc.devine.domain.complaint.entity.Complaint;
import com.umc.devine.domain.complaint.entity.ComplaintEvidence;
import com.umc.devine.domain.complaint.enums.ComplaintReasonCode;
import com.umc.devine.domain.complaint.enums.ComplaintStatus;
import com.umc.devine.domain.complaint.enums.ComplaintTargetType;
import com.umc.devine.domain.complaint.exception.ComplaintException;
import com.umc.devine.domain.complaint.exception.code.ComplaintErrorReason;
import com.umc.devine.domain.complaint.helper.ComplaintTargetReader;
import com.umc.devine.domain.complaint.repository.ComplaintEvidenceRepository;
import com.umc.devine.domain.complaint.repository.ComplaintRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.infrastructure.email.EmailNotificationEvent;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class ComplaintCommandServiceImpl implements ComplaintCommandService {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int DAILY_LIMIT = 5;
    private static final String OPERATIONS_EMAIL = "projectdevine2025@gmail.com";
    private static final List<ComplaintStatus> IN_PROGRESS_STATUSES =
            List.of(ComplaintStatus.PENDING, ComplaintStatus.IN_REVIEW);
    /** complaint의 UNIQUE(complainant_member_id, target_type, target_id) 인덱스 이름 (V20261108000000__337_alter_complaint_reason.sql). */
    private static final String COMPLAINANT_TARGET_UNIQUE_INDEX = "uk_complaint_complainant_target";

    private final MemberBlockRepository blockRepository;
    private final ComplaintRepository complaintRepository;
    private final ComplaintEvidenceRepository complaintEvidenceRepository;
    private final MemberRepository memberRepository;
    private final ComplaintTargetReader targetReader;
    private final ComplaintModerationService moderationService;
    private final ApplicationEventPublisher eventPublisher;

    @Value("${complaint.evidence.enabled:false}")
    private boolean evidenceEnabled;

    private record Target(Member respondent, Long targetId, String displayName, String blockTargetNickname) {}

    @Override
    public ComplaintResDTO.CreateRes create(Member complainant, ComplaintReqDTO.CreateReq request) {
        validateDetail(request);

        Target target = resolveTarget(complainant, request);

        if (request.targetType() == ComplaintTargetType.DEVELOPER) {
            lockComplainant(complainant);
        }
        validateNotDuplicated(complainant, request.targetType(), target);
        validateDailyLimit(complainant, request.targetType(), target);

        Complaint complaint = saveComplaint(Complaint.builder()
                .complainant(complainant)
                .respondentMember(target.respondent())
                .targetType(request.targetType())
                .targetId(target.targetId())
                .reasonCode(request.reasonCode())
                .detail(request.detail())
                .build());

        if (evidenceEnabled) {
            complaintEvidenceRepository.save(ComplaintEvidence.builder()
                    .complaint(complaint)
                    .content(targetReader.buildEvidence(request.targetType(), target.targetId(), target.respondent()))
                    .build());
        }

        moderationService.blindOnCreate(complaint);
        notifyOperations(complaint);

        return ComplaintResDTO.CreateRes.builder()
                .complaintId(complaint.getId())
                .targetType(complaint.getTargetType())
                .targetName(target.displayName())
                .blockTargetNickname(target.blockTargetNickname())
                .blockTargetAlreadyBlocked(blockRepository.existsByBlockerIdAndTargetId(complainant.getId(), target.respondent().getId()))
                .build();
    }

    private void validateDetail(ComplaintReqDTO.CreateReq request) {
        if (request.reasonCode() == ComplaintReasonCode.ETC && !StringUtils.hasText(request.detail())) {
            throw new ComplaintException(ComplaintErrorReason.DETAIL_REQUIRED);
        }
    }

    private Target resolveTarget(Member complainant, ComplaintReqDTO.CreateReq request) {
        return switch (request.targetType()) {
            case PROJECT -> resolveProject(complainant, request.targetId());
            case DEVELOPER -> resolveDeveloper(complainant, request.targetNickname());
            case CHAT -> resolveChatMessage(complainant, request.targetId());
        };
    }

    private Target resolveProject(Member complainant, Long projectId) {
        if (projectId == null) {
            throw new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND);
        }
        Project project = targetReader.findVisibleProjectWithMember(projectId)
                .orElseThrow(() -> new ComplaintException(invisibleProjectReason(complainant, projectId)));
        if (project.isOwnedBy(complainant)) {
            throw new ComplaintException(ComplaintErrorReason.SELF_COMPLAINT);
        }
        Member pm = project.getMember();
        if (blockRepository.existsBetween(complainant.getId(), pm.getId())) {
            throw new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND);
        }
        return new Target(pm, project.getId(), project.getName(), pm.getNickname());
    }

    /**
     * 프로젝트는 신고가 접수되면 바로 가려지므로, 같은 신고자의 다음 요청은 프로젝트를 조회하지 못한다.
     * 본인이 이미 신고한 프로젝트면 대상 없음이 아니라 중복 신고로 응답한다. 삭제된 프로젝트는 대상 없음을 유지한다.
     */
    private ComplaintErrorReason invisibleProjectReason(Member complainant, Long projectId) {
        boolean alreadyReported = targetReader.findBlindableProject(projectId).isPresent()
                && complaintRepository.existsByComplainantIdAndTargetTypeAndTargetId(
                        complainant.getId(), ComplaintTargetType.PROJECT, projectId);
        return alreadyReported ? ComplaintErrorReason.DUPLICATE_TARGET : ComplaintErrorReason.TARGET_NOT_FOUND;
    }

    private Target resolveDeveloper(Member complainant, String nickname) {
        if (!StringUtils.hasText(nickname)) {
            throw new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND);
        }
        Member respondent = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND));
        if (respondent.getId().equals(complainant.getId())) {
            throw new ComplaintException(ComplaintErrorReason.SELF_COMPLAINT);
        }
        if (blockRepository.existsBetween(complainant.getId(), respondent.getId())) {
            throw new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND);
        }
        return new Target(respondent, null, respondent.getNickname(), respondent.getNickname());
    }

    private Target resolveChatMessage(Member complainant, Long chatMessageId) {
        ChatMessage message = targetReader.findChatMessage(chatMessageId)
                .orElseThrow(() -> new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND));

        ChatRoom room = message.getChatRoom();
        boolean participant = room.getMember1().getId().equals(complainant.getId())
                || room.getMember2().getId().equals(complainant.getId());
        if (!participant) {
            throw new ComplaintException(ComplaintErrorReason.TARGET_NOT_FOUND);
        }

        Member sender = message.getSender();
        if (sender.getId().equals(complainant.getId())) {
            throw new ComplaintException(ComplaintErrorReason.SELF_COMPLAINT);
        }
        return new Target(sender, message.getId(), ComplaintTargetReader.CHAT_MESSAGE_NAME, sender.getNickname());
    }

    /**
     * 회원 신고는 target_id가 null이라 uk_complaint_complainant_target이 적용되지 않는다.
     * 같은 회원을 동시에 신고한 두 요청이 모두 중복 검사를 통과해 진행 중 신고가 두 건 저장되지 않도록,
     * 신고자 행을 잠가 같은 신고자의 회원 신고를 직렬화한다. 늦은 요청은 앞선 요청이 커밋된 뒤에 중복 검사를 한다.
     */
    private void lockComplainant(Member complainant) {
        memberRepository.findByIdForUpdate(complainant.getId());
    }

    private void validateNotDuplicated(Member complainant, ComplaintTargetType targetType, Target target) {
        if (targetType == ComplaintTargetType.DEVELOPER) {
            boolean inProgress = complaintRepository
                    .existsByComplainantIdAndRespondentMemberIdAndTargetTypeAndStatusIn(
                            complainant.getId(), target.respondent().getId(), targetType, IN_PROGRESS_STATUSES);
            if (inProgress) {
                throw new ComplaintException(ComplaintErrorReason.DUPLICATE_RESPONDENT);
            }
            return;
        }

        if (complaintRepository.existsByComplainantIdAndTargetTypeAndTargetId(
                complainant.getId(), targetType, target.targetId())) {
            throw new ComplaintException(ComplaintErrorReason.DUPLICATE_TARGET);
        }
    }

    private Complaint saveComplaint(Complaint complaint) {
        try {
            return complaintRepository.saveAndFlush(complaint);
        } catch (DataIntegrityViolationException e) {
            // 같은 프로젝트·채팅 메시지 신고가 동시에 들어오면 위 사전 검사를 둘 다 통과할 수 있다.
            // 이때 유일 인덱스에 걸린 쪽도 사전 검사와 같은 409로 응답한다.
            // 다른 제약(FK 등) 위반은 중복 신고가 아니므로 그대로 던진다.
            if (!isDuplicateTarget(e)) {
                throw e;
            }
            throw new ComplaintException(ComplaintErrorReason.DUPLICATE_TARGET);
        }
    }

    private boolean isDuplicateTarget(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException violation
                && COMPLAINANT_TARGET_UNIQUE_INDEX.equalsIgnoreCase(violation.getConstraintName());
    }

    private void validateDailyLimit(Member complainant, ComplaintTargetType targetType, Target target) {
        LocalDate today = LocalDate.now(KST);
        LocalDateTime from = today.atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay().minusNanos(1);

        if (complaintRepository.countByComplainantIdAndCreatedAtBetween(complainant.getId(), from, to) >= DAILY_LIMIT) {
            // 같은 대상을 동시에 신고해 둘 다 중복 검사를 통과했는데, 앞선 요청이 그 사이 커밋되면서 한도를 채웠을 수 있다.
            // 이 경우는 한도 초과가 아니라 중복 신고이므로 중복 여부를 한 번 더 확인한다.
            validateNotDuplicated(complainant, targetType, target);
            throw new ComplaintException(ComplaintErrorReason.DAILY_LIMIT_EXCEEDED);
        }
    }

    private void notifyOperations(Complaint complaint) {
        eventPublisher.publishEvent(EmailNotificationEvent.builder()
                .to(OPERATIONS_EMAIL)
                .subject("[DeVine] 새 신고가 접수됐습니다 (신고 번호 %d)".formatted(complaint.getId()))
                .body("신고 번호: %d<br />대상 종류: %s".formatted(complaint.getId(), complaint.getTargetType()))
                .build());
    }
}
