package com.umc.devine.domain.coupon.helper;

import com.umc.devine.domain.coupon.entity.Coupon;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 생성권 지급(TICKET) 쿠폰의 생성권을 회원 크레딧에 더한다.
 * 호출자의 트랜잭션 안에서만 동작해 쿠폰 발급/사용 처리와 함께 커밋되거나 함께 롤백된다.
 * 주의: 벌크 UPDATE가 영속성 컨텍스트를 비우므로, 쿠폰 엔티티 변경은 이 호출 전에 끝내야 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponTicketGranter {

    private final MemberReportCreditRepository memberReportCreditRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public void grant(Coupon coupon, List<Member> members) {
        if (members.isEmpty()) {
            return;
        }
        int count = Math.toIntExact(coupon.getDiscountValue());
        members.forEach(member -> memberReportCreditRepository.insertIfNotExists(member.getId(), 0));

        int updated = memberReportCreditRepository.addFreeCreditsByMembers(members, count);
        if (updated != members.size()) {
            log.error("[CouponTicket] 생성권 지급 행 수 불일치 - couponId: {}, expected: {}, updated: {}",
                    coupon.getId(), members.size(), updated);
            throw new CouponException(CouponErrorReason.TICKET_GRANT_FAILED);
        }
        log.info("[CouponTicket] 생성권 지급 - couponId: {}, members: {}, countPerMember: {}",
                coupon.getId(), members.size(), count);
    }
}
