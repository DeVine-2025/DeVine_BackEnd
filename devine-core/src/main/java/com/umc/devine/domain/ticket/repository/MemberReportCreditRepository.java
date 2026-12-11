package com.umc.devine.domain.ticket.repository;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.ticket.entity.MemberReportCredit;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MemberReportCreditRepository extends JpaRepository<MemberReportCredit, Long> {

    Optional<MemberReportCredit> findByMember(Member member);

    /** 크레딧 회수처럼 읽고-계산해서-쓰는 경로용. 동시 사용으로 인한 lost update를 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM MemberReportCredit c WHERE c.member = :member")
    Optional<MemberReportCredit> findByMemberForUpdate(@Param("member") Member member);


    /** 중복 무시 삽입. 이미 행이 있으면 아무 작업도 하지 않는다 (멱등). 가입 기본 지급처럼 무상분으로 만든다. */
    @Modifying
    @Query(value = "INSERT INTO member_report_credit (member_id, paid_count, free_count) VALUES (:memberId, 0, :freeCount) ON CONFLICT (member_id) DO NOTHING", nativeQuery = true)
    void insertIfNotExists(@Param("memberId") Long memberId, @Param("freeCount") int freeCount);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MemberReportCredit c SET c.paidCount = c.paidCount + :amount WHERE c.member = :member")
    int addPaidCreditsByMember(@Param("member") Member member, @Param("amount") int amount);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MemberReportCredit c SET c.freeCount = c.freeCount + :amount WHERE c.member = :member")
    int addFreeCreditsByMember(@Param("member") Member member, @Param("amount") int amount);

    /** 여러 회원에게 같은 수량의 무상분을 한 번에 지급 (생성권 지급 쿠폰 일괄 발급용). 반환값은 갱신된 행 수. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE MemberReportCredit c SET c.freeCount = c.freeCount + :amount WHERE c.member IN :members")
    int addFreeCreditsByMembers(@Param("members") List<Member> members, @Param("amount") int amount);

    /** 원자적 차감 (createReport의 동시성 제어용). 무상분이 없으면 0건 업데이트. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE MemberReportCredit c SET c.freeCount = c.freeCount - 1 WHERE c.member = :member AND c.freeCount > 0")
    int useFreeCreditByMember(@Param("member") Member member);

    /** 원자적 차감. 유료분이 없으면 0건 업데이트. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE MemberReportCredit c SET c.paidCount = c.paidCount - 1 WHERE c.member = :member AND c.paidCount > 0")
    int usePaidCreditByMember(@Param("member") Member member);
}
