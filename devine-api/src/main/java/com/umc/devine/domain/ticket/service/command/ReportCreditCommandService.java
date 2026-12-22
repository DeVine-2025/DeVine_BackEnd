package com.umc.devine.domain.ticket.service.command;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.ticket.enums.CreditSource;

public interface ReportCreditCommandService {
    /** 크레딧 1 원자적 차감. 무상분을 먼저 쓰고 차감한 쪽을 반환. 잔여 0이면 TicketException(INSUFFICIENT_CREDITS) */
    CreditSource useCreditAtomic(Member member);
    /** 현재 트랜잭션 안에서 차감했던 쪽으로 크레딧 1 환불. 출처를 모르면(null) 유료분으로 돌린다. 환불 행이 없으면 로그만 남긴다. */
    void refundCreditInCurrentTransaction(Member member, CreditSource source);
    /** 회원가입 시 초기 크레딧 지급. MemberReportCredit 행이 없으면 생성 */
    void initializeCredit(Member member);
}
