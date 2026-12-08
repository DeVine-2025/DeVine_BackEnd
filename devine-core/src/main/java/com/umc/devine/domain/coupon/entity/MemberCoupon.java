package com.umc.devine.domain.coupon.entity;

import com.umc.devine.domain.coupon.enums.MemberCouponStatus;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.payment.entity.Payment;
import com.umc.devine.global.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "member_coupon")
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Getter
public class MemberCoupon extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "member_coupon_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "coupon_id", nullable = false)
    private Coupon coupon;

    /** 코드 등록으로 발급된 경우에만 채워진다 (전체/특정유저 직접 발급은 null). 같은 회원의 동일 코드 중복 등록 방지에 사용. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "coupon_code_id")
    private CouponCode couponCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemberCouponStatus status;

    @Column(name = "used_at")
    private LocalDateTime usedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id")
    private Payment payment;

    public static MemberCoupon issueTo(Member member, Coupon coupon) {
        return MemberCoupon.builder()
                .member(member)
                .coupon(coupon)
                .status(MemberCouponStatus.AVAILABLE)
                .build();
    }

    public static MemberCoupon issueFromCode(Member member, Coupon coupon, CouponCode couponCode) {
        return MemberCoupon.builder()
                .member(member)
                .coupon(coupon)
                .couponCode(couponCode)
                .status(MemberCouponStatus.AVAILABLE)
                .build();
    }

    public void use(Payment payment) {
        this.status = MemberCouponStatus.USED;
        this.usedAt = LocalDateTime.now();
        this.payment = payment;
    }

    /** 생성권 지급(TICKET) 쿠폰을 결제 없이 지급 완료 처리한다. */
    public void redeemForCredits() {
        this.status = MemberCouponStatus.USED;
        this.usedAt = LocalDateTime.now();
    }

    public boolean isAvailable() {
        return this.status == MemberCouponStatus.AVAILABLE;
    }
}
