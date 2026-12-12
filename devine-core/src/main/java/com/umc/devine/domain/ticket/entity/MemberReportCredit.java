package com.umc.devine.domain.ticket.entity;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.global.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "member_report_credit")
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Getter
public class MemberReportCredit extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "member_report_credit_id")
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false, unique = true)
    private Member member;

    @Column(name = "paid_count", nullable = false)
    private Integer paidCount;

    @Column(name = "free_count", nullable = false)
    private Integer freeCount;

    public static MemberReportCredit of(Member member, int paidCount) {
        return of(member, paidCount, 0);
    }

    public static MemberReportCredit of(Member member, int paidCount, int freeCount) {
        return MemberReportCredit.builder()
                .member(member)
                .paidCount(paidCount)
                .freeCount(freeCount)
                .build();
    }

    public int getRemainingCount() {
        return this.paidCount + this.freeCount;
    }

    /**
     * 결제로 받은 유료분만 회수하되 잔액이 부족하면 0에서 멈춘다(음수 방지).
     * @return 실제로 회수된 크레딧 수
     */
    public int revokeUpTo(int amount) {
        int revoked = Math.min(this.paidCount, amount);
        this.paidCount -= revoked;
        return revoked;
    }

    public void forfeitAll() {
        this.paidCount = 0;
        this.freeCount = 0;
    }

    public boolean hasCredits() {
        return getRemainingCount() > 0;
    }
}
