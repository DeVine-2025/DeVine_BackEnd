package com.umc.devine.domain.coupon.service.command;

import com.umc.devine.domain.coupon.dto.CouponResDTO;
import com.umc.devine.domain.coupon.entity.Coupon;
import com.umc.devine.domain.coupon.entity.CouponCode;
import com.umc.devine.domain.coupon.entity.MemberCoupon;
import com.umc.devine.domain.coupon.enums.DiscountType;
import com.umc.devine.domain.coupon.enums.MemberCouponStatus;
import com.umc.devine.domain.coupon.exception.CouponException;
import com.umc.devine.domain.coupon.exception.code.CouponErrorReason;
import com.umc.devine.domain.coupon.repository.CouponCodeRepository;
import com.umc.devine.domain.coupon.repository.CouponRepository;
import com.umc.devine.domain.coupon.repository.MemberCouponRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.ticket.entity.MemberReportCredit;
import com.umc.devine.domain.ticket.repository.MemberReportCreditRepository;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CouponCommandServiceTest extends IntegrationTestSupport {

    @Autowired
    private CouponCommandService couponCommandService;

    @Autowired
    private CouponRepository couponRepository;

    @Autowired
    private CouponCodeRepository couponCodeRepository;

    @Autowired
    private MemberCouponRepository memberCouponRepository;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MemberReportCreditRepository memberReportCreditRepository;

    private Member member;
    private Coupon coupon;

    @BeforeEach
    void setUp() {
        member = memberRepository.save(Member.builder()
                .clerkId("coupon-cmd-member")
                .nickname("coupon-cmd-member")
                .used(MemberStatus.ACTIVE)
                .mainType(MemberMainType.DEVELOPER)
                .build());

        coupon = couponRepository.save(Coupon.builder()
                .name("코드 등록 쿠폰")
                .discountType(DiscountType.FIXED_AMOUNT)
                .discountValue(1000L)
                .issuedCount(1)
                .usedCount(0)
                .validFrom(LocalDateTime.now().minusDays(1))
                .validUntil(LocalDateTime.now().plusDays(7))
                .isActive(true)
                .build());
    }

    @AfterEach
    void tearDown() {
        memberCouponRepository.deleteAll();
        couponCodeRepository.deleteAll();
        couponRepository.deleteAll();
        memberReportCreditRepository.deleteAll();
        memberRepository.deleteAll();
    }

    @Nested
    @DisplayName("registerByCode")
    class RegisterByCode {

        @Test
        @DisplayName("유효한 코드를 등록하면 보유 쿠폰이 생성되고 코드는 사용 처리된다")
        void registersCode() {
            CouponCode couponCode = couponCodeRepository.save(CouponCode.of(coupon, "ABCD1234", 1));

            CouponResDTO.MemberCouponDTO result = couponCommandService.registerByCode("abcd1234", member);

            assertThat(result.couponName()).isEqualTo("코드 등록 쿠폰");
            CouponCode reloaded = couponCodeRepository.findById(couponCode.getId()).orElseThrow();
            assertThat(reloaded.isRedeemable()).isFalse();
        }

        @Test
        @DisplayName("공유 코드(maxUses > 1)는 서로 다른 회원이 각각 등록할 수 있다")
        void sharedCodeCanBeRegisteredByMultipleMembers() {
            CouponCode couponCode = couponCodeRepository.save(CouponCode.of(coupon, "SHARE0001", 2));
            Member another = memberRepository.save(Member.builder()
                    .clerkId("coupon-cmd-member-3")
                    .nickname("coupon-cmd-member-3")
                    .used(MemberStatus.ACTIVE)
                    .mainType(MemberMainType.DEVELOPER)
                    .build());

            couponCommandService.registerByCode(couponCode.getCode(), member);
            couponCommandService.registerByCode(couponCode.getCode(), another);

            CouponCode reloaded = couponCodeRepository.findById(couponCode.getId()).orElseThrow();
            assertThat(reloaded.isRedeemable()).isFalse();
        }

        @Test
        @DisplayName("같은 회원이 동일한 공유 코드를 두 번 등록하면 예외가 발생한다")
        void throwsWhenSameMemberRegistersSharedCodeTwice() {
            CouponCode couponCode = couponCodeRepository.save(CouponCode.of(coupon, "SHARE0002", 5));

            couponCommandService.registerByCode(couponCode.getCode(), member);

            assertThatThrownBy(() -> couponCommandService.registerByCode(couponCode.getCode(), member))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.COUPON_CODE_ALREADY_USED_BY_MEMBER));
        }

        @Test
        @DisplayName("관리자가 직접 발급한 쿠폰의 코드를 등록하면 400(ALREADY_HAS_COUPON)으로 거부된다")
        void throwsWhenMemberAlreadyHoldsCouponIssuedDirectly() {
            memberCouponRepository.save(MemberCoupon.issueTo(member, coupon));
            couponCodeRepository.save(CouponCode.of(coupon, "DIRECT01", 10));

            assertThatThrownBy(() -> couponCommandService.registerByCode("DIRECT01", member))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.ALREADY_HAS_COUPON));
        }

        @Test
        @DisplayName("존재하지 않는 코드면 예외가 발생한다")
        void throwsWhenCodeNotFound() {
            assertThatThrownBy(() -> couponCommandService.registerByCode("NOPE0000", member))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.COUPON_CODE_NOT_FOUND));
        }

        @Test
        @DisplayName("이미 등록된 코드면 예외가 발생한다")
        void throwsWhenAlreadyRedeemed() {
            CouponCode couponCode = couponCodeRepository.save(CouponCode.of(coupon, "USED0001", 1));
            couponCommandService.registerByCode("USED0001", member);

            Member another = memberRepository.save(Member.builder()
                    .clerkId("coupon-cmd-member-2")
                    .nickname("coupon-cmd-member-2")
                    .used(MemberStatus.ACTIVE)
                    .mainType(MemberMainType.DEVELOPER)
                    .build());

            assertThatThrownBy(() -> couponCommandService.registerByCode(couponCode.getCode(), another))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.COUPON_CODE_ALREADY_REDEEMED));
        }

        @Test
        @DisplayName("쿠폰이 만료된 상태면 예외가 발생한다")
        void throwsWhenCouponExpired() {
            Coupon expired = couponRepository.save(Coupon.builder()
                    .name("만료 쿠폰")
                    .discountType(DiscountType.FIXED_AMOUNT)
                    .discountValue(1000L)
                    .issuedCount(1)
                    .usedCount(0)
                    .validFrom(LocalDateTime.now().minusDays(10))
                    .validUntil(LocalDateTime.now().minusDays(1))
                    .isActive(true)
                    .build());
            CouponCode couponCode = couponCodeRepository.save(CouponCode.of(expired, "EXPIRED1", 1));

            assertThatThrownBy(() -> couponCommandService.registerByCode(couponCode.getCode(), member))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.COUPON_NOT_USABLE));
        }
    }

    @Nested
    @DisplayName("registerByCode - 생성권 지급(TICKET) 쿠폰")
    class RegisterTicketCoupon {

        private Coupon ticketCoupon(long count) {
            return couponRepository.save(Coupon.builder()
                    .name("SOPT 생성권 쿠폰")
                    .discountType(DiscountType.TICKET)
                    .discountValue(count)
                    .issuedCount(10)
                    .usedCount(0)
                    .validFrom(LocalDateTime.now().minusDays(1))
                    .validUntil(LocalDateTime.now().plusDays(7))
                    .isActive(true)
                    .build());
        }

        private int remainingCredits(Member target) {
            return memberReportCreditRepository.findByMember(target)
                    .map(MemberReportCredit::getRemainingCount)
                    .orElse(0);
        }

        @Test
        @DisplayName("코드를 등록하면 생성권이 즉시 지급되고 보유 쿠폰은 사용 처리된다")
        void grantsCreditsImmediately() {
            memberReportCreditRepository.save(MemberReportCredit.of(member, 1));
            Coupon coupon = ticketCoupon(2);
            couponCodeRepository.save(CouponCode.of(coupon, "SOPTTICKET", 10));

            CouponResDTO.MemberCouponDTO result = couponCommandService.registerByCode("soptticket", member);

            assertThat(result.discountType()).isEqualTo(DiscountType.TICKET);
            assertThat(result.discountValue()).isEqualTo(2L);
            assertThat(result.status()).isEqualTo(MemberCouponStatus.USED);
            assertThat(result.isUsable()).isFalse();
            assertThat(remainingCredits(member)).isEqualTo(3);
            assertThat(couponRepository.findById(coupon.getId()).orElseThrow().getUsedCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("크레딧 행이 없는 회원도 생성권을 받는다")
        void createsCreditRowWhenMissing() {
            Coupon coupon = ticketCoupon(1);
            couponCodeRepository.save(CouponCode.of(coupon, "NOROW001", 1));

            couponCommandService.registerByCode("NOROW001", member);

            assertThat(remainingCredits(member)).isEqualTo(1);
        }

        @Test
        @DisplayName("같은 회원이 공유 코드를 다시 등록하면 거부되고 생성권은 한 번만 지급된다")
        void rejectsDuplicateRegistration() {
            Coupon coupon = ticketCoupon(1);
            couponCodeRepository.save(CouponCode.of(coupon, "SHARED01", 10));
            couponCommandService.registerByCode("SHARED01", member);

            assertThatThrownBy(() -> couponCommandService.registerByCode("SHARED01", member))
                    .isInstanceOf(CouponException.class);
            assertThat(remainingCredits(member)).isEqualTo(1);
        }

        @Test
        @DisplayName("같은 쿠폰의 다른 코드를 등록하면 400(ALREADY_HAS_COUPON)으로 거부되고 생성권은 추가 지급되지 않는다")
        void rejectsAnotherCodeOfSameCoupon() {
            Coupon coupon = ticketCoupon(1);
            couponCodeRepository.save(CouponCode.of(coupon, "FIRST001", 1));
            couponCodeRepository.save(CouponCode.of(coupon, "SECOND01", 1));
            couponCommandService.registerByCode("FIRST001", member);

            assertThatThrownBy(() -> couponCommandService.registerByCode("SECOND01", member))
                    .isInstanceOf(CouponException.class)
                    .satisfies(e -> assertThat(((CouponException) e).getReason())
                            .isEqualTo(CouponErrorReason.ALREADY_HAS_COUPON));
            assertThat(remainingCredits(member)).isEqualTo(1);
        }
    }
}
