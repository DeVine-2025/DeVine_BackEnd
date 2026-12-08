package com.umc.devine.domain.coupon.service.command;

import com.umc.devine.domain.coupon.converter.CouponConverter;
import com.umc.devine.domain.coupon.dto.CouponResDTO;
import com.umc.devine.domain.coupon.entity.Coupon;
import com.umc.devine.domain.coupon.entity.CouponCode;
import com.umc.devine.domain.coupon.entity.MemberCoupon;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import com.umc.devine.domain.coupon.helper.CouponTicketGranter;
import com.umc.devine.domain.coupon.repository.CouponRepository;
import com.umc.devine.domain.coupon.repository.MemberCouponRepository;
import com.umc.devine.domain.coupon.repository.CouponCodeRepository;
import com.umc.devine.domain.member.entity.Member;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class CouponCommandServiceImpl implements CouponCommandService {

    /** member_coupon의 UNIQUE(coupon_id, member_id) 제약 이름 (V20260724120000__284_add_coupon_tables.sql). */
    private static final String MEMBER_COUPON_UNIQUE_CONSTRAINT = "member_coupon_unique_coupon_member";

    private final CouponCodeRepository couponCodeRepository;
    private final MemberCouponRepository memberCouponRepository;
    private final CouponRepository couponRepository;
    private final CouponTicketGranter couponTicketGranter;

    @Override
    public CouponResDTO.MemberCouponDTO registerByCode(String code, Member member) {
        // 동일한 코드를 여러 요청이 동시에 등록하면 두 요청 모두 UNREDEEMED를 읽고 각자 보유 쿠폰을 만들 수 있어
        // SELECT FOR UPDATE로 잠그고 재확인한다.
        CouponCode couponCode = couponCodeRepository.findByCodeWithLock(code.trim().toUpperCase())
                .orElseThrow(() -> new CouponException(CouponErrorReason.COUPON_CODE_NOT_FOUND));

        if (!couponCode.isRedeemable()) {
            throw new CouponException(CouponErrorReason.COUPON_CODE_ALREADY_REDEEMED);
        }

        Coupon coupon = couponCode.getCoupon();
        if (!coupon.isUsable()) {
            throw new CouponException(CouponErrorReason.COUPON_NOT_USABLE);
        }

        // 공유 코드(max_uses > 1)를 같은 회원이 다시 등록하는 것을 막는다.
        if (memberCouponRepository.existsByMemberAndCouponCode(member, couponCode)) {
            throw new CouponException(CouponErrorReason.COUPON_CODE_ALREADY_USED_BY_MEMBER);
        }
        // 회원당 쿠폰 1장(UNIQUE coupon_id, member_id)이라 같은 쿠폰의 다른 코드나 직접 발급분이 있으면 저장 단계에서 500이 난다.
        if (memberCouponRepository.existsByMemberAndCoupon(member, coupon)) {
            throw new CouponException(CouponErrorReason.ALREADY_HAS_COUPON);
        }

        couponCode.incrementUsedCount();
        MemberCoupon issued = MemberCoupon.issueFromCode(member, coupon, couponCode);
        boolean ticketCoupon = !coupon.getDiscountType().isDiscount();
        if (ticketCoupon) {
            // 생성권 지급 쿠폰은 등록 즉시 지급하고 사용 처리한다 (결제에 쓰이는 쿠폰이 아님).
            issued.redeemForCredits();
        }
        MemberCoupon memberCoupon;
        try {
            memberCoupon = memberCouponRepository.saveAndFlush(issued);
        } catch (DataIntegrityViolationException e) {
            // 같은 쿠폰의 다른 코드를 동시에 등록하면 서로 다른 코드 행을 잠가 위 사전 검사를 둘 다 통과할 수 있다.
            // 이때 UNIQUE(coupon_id, member_id)에 걸린 쪽도 사전 검사와 같은 400으로 응답한다.
            // 다른 제약(FK 등) 위반은 중복 보유가 아니므로 그대로 던진다.
            if (!isDuplicateMemberCoupon(e)) {
                throw e;
            }
            throw new CouponException(CouponErrorReason.ALREADY_HAS_COUPON);
        }
        CouponResDTO.MemberCouponDTO response = CouponConverter.toMemberCouponDTO(memberCoupon);

        if (ticketCoupon) {
            couponRepository.incrementUsedCountById(coupon.getId());
            // 벌크 UPDATE가 영속성 컨텍스트를 비우므로 응답 DTO를 먼저 만든 뒤 지급한다.
            couponTicketGranter.grant(coupon, List.of(member));
        }
        return response;
    }

    private boolean isDuplicateMemberCoupon(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException violation
                && MEMBER_COUPON_UNIQUE_CONSTRAINT.equalsIgnoreCase(violation.getConstraintName());
    }
}
