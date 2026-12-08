package com.umc.devine.domain.coupon.service.command;

import com.umc.devine.domain.coupon.entity.Coupon;
import com.umc.devine.domain.coupon.entity.CouponCode;
import com.umc.devine.domain.coupon.enums.DiscountType;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import com.umc.devine.domain.coupon.repository.CouponCodeRepository;
import com.umc.devine.domain.coupon.repository.CouponRepository;
import com.umc.devine.domain.coupon.repository.MemberCouponRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

/**
 * 같은 회원이 같은 쿠폰의 서로 다른 코드를 동시에 등록하면, 두 요청이 서로 다른 coupon_code 행을 잠그므로
 * 둘 다 보유 여부 사전 검사를 통과할 수 있다. 사전 검사가 놓친 경우를 재현하기 위해 검사만 false로 고정하고
 * 유일 제약(member_coupon_unique_coupon_member)은 실제 DB에 맡긴다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CouponRegisterConcurrencyTest extends IntegrationTestSupport {

    @Autowired private CouponCommandService couponCommandService;
    @Autowired private CouponRepository couponRepository;
    @Autowired private CouponCodeRepository couponCodeRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoSpyBean private MemberCouponRepository memberCouponRepository;

    private Member member;
    private Coupon coupon;

    @BeforeEach
    void setUp() {
        member = memberRepository.save(Member.builder()
                .clerkId("coupon-race-member")
                .nickname("coupon-race-member")
                .used(MemberStatus.ACTIVE)
                .mainType(MemberMainType.DEVELOPER)
                .build());
        coupon = couponRepository.save(Coupon.builder()
                .name("경합 쿠폰")
                .discountType(DiscountType.FIXED_AMOUNT)
                .discountValue(1000L)
                .issuedCount(2)
                .usedCount(0)
                .validFrom(LocalDateTime.now().minusDays(1))
                .validUntil(LocalDateTime.now().plusDays(7))
                .isActive(true)
                .build());
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_coupon WHERE member_id = ?", member.getId());
        jdbcTemplate.update("DELETE FROM coupon_code WHERE coupon_id = ?", coupon.getId());
        jdbcTemplate.update("DELETE FROM coupon WHERE coupon_id = ?", coupon.getId());
        jdbcTemplate.update("DELETE FROM member WHERE member_id = ?", member.getId());
    }

    @Test
    @DisplayName("보유 여부 사전 검사를 통과했더라도 유일 제약에 걸리면 400(ALREADY_HAS_COUPON)으로 거부되고 코드 사용 수는 늘지 않는다")
    void rejectsWhenUniqueConstraintViolatedAfterPreCheck() {
        couponCodeRepository.save(CouponCode.of(coupon, "RACE0001", 1));
        CouponCode second = couponCodeRepository.save(CouponCode.of(coupon, "RACE0002", 1));
        couponCommandService.registerByCode("RACE0001", member);

        doReturn(false).when(memberCouponRepository).existsByMemberAndCoupon(any(), any());

        assertThatThrownBy(() -> couponCommandService.registerByCode("RACE0002", member))
                .isInstanceOf(CouponException.class)
                .satisfies(e -> assertThat(((CouponException) e).getReason())
                        .isEqualTo(CouponErrorReason.ALREADY_HAS_COUPON));
        assertThat(couponCodeRepository.findById(second.getId()).orElseThrow().getUsedCount()).isZero();
    }

    @Test
    @DisplayName("회원당 쿠폰 1장 제약이 아닌 다른 무결성 위반은 ALREADY_HAS_COUPON으로 바꾸지 않고 그대로 던진다")
    void rethrowsOtherIntegrityViolation() {
        CouponCode code = couponCodeRepository.save(CouponCode.of(coupon, "RACE0003", 1));
        DataIntegrityViolationException other = new DataIntegrityViolationException("다른 제약 위반");
        doThrow(other).when(memberCouponRepository).saveAndFlush(any());

        assertThatThrownBy(() -> couponCommandService.registerByCode("RACE0003", member))
                .isSameAs(other);
        assertThat(couponCodeRepository.findById(code.getId()).orElseThrow().getUsedCount()).isZero();
    }
}
