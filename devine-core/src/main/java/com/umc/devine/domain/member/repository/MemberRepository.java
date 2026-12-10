package com.umc.devine.domain.member.repository;

import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.querydsl.MemberQueryDsl;
import com.umc.devine.domain.techstack.enums.TechName;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MemberRepository extends JpaRepository<Member, Long>, MemberQueryDsl {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m WHERE m.id = :firstId OR m.id = :secondId ORDER BY m.id")
    List<Member> lockPair(@Param("firstId") Long firstId, @Param("secondId") Long secondId);

    @Query("SELECT m FROM Member m WHERE m.nickname = :nickname AND m.used = 'ACTIVE'")
    Optional<Member> findByNickname(@Param("nickname") String nickname);

    /** 관리자용 조회. 정지/강제탈퇴예정 등 ACTIVE가 아닌 회원도 찾아야 하므로 상태로 거르지 않는다. */
    @Query("SELECT m FROM Member m WHERE m.nickname = :nickname")
    Optional<Member> findByNicknameIncludingInactive(@Param("nickname") String nickname);

    /** 닉네임 중복 검사용. uk_member_nickname이 모든 상태에 적용되므로 상태로 거르지 않는다. */
    @Query("SELECT COUNT(m) > 0 FROM Member m WHERE m.nickname = :nickname")
    boolean existsByNicknameInAnyStatus(@Param("nickname") String nickname);

    @Query("SELECT DISTINCT m FROM Member m " +
           "WHERE m.disclosure = true " +
           "AND m.used = 'ACTIVE' " +
           "AND NOT EXISTS (SELECT 1 FROM MemberBlock b WHERE (b.blocker.id = :viewerId AND b.target = m) OR (b.target.id = :viewerId AND b.blocker = m)) " +
           "AND (:categories IS NULL OR EXISTS (SELECT 1 FROM MemberCategory mc WHERE mc.member = m AND mc.category.genre IN :categories)) " +
           "AND (:techstackNames IS NULL OR EXISTS (SELECT 1 FROM DevTechstack dt WHERE dt.member = m AND dt.techstack.name IN :techstackNames)) " +
           // 포지션: 보유 기술스택의 최상위 스택 기준 (추천 쿼리의 포지션 조건과 동일)
           "AND (:positions IS NULL OR EXISTS (SELECT 1 FROM DevTechstack pdt JOIN pdt.techstack pt LEFT JOIN pt.parentStack proot " +
           "WHERE pdt.member = m AND ((pt.parentStack IS NULL AND pt.name IN :positions) " +
           "OR (proot.parentStack IS NULL AND proot.name IN :positions)))) " +
           "ORDER BY m.createdAt DESC")
    Page<Member> findDevelopersByFilters(
            @Param("viewerId") Long viewerId,
            @Param("categories") List<CategoryGenre> categories,
            @Param("techstackNames") List<TechName> techstackNames,
            @Param("positions") List<TechName> positions,
            Pageable pageable);

    @Query("SELECT m FROM Member m WHERE m.clerkId = :clerkId AND m.used = 'ACTIVE'")
    Optional<Member> findByClerkId(@Param("clerkId") String clerkId);

    @Query("SELECT m FROM Member m WHERE m.clerkId = :clerkId AND m.used IN :statuses")
    Optional<Member> findByClerkIdAndUsedIn(@Param("clerkId") String clerkId,
                                            @Param("statuses") Collection<MemberStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m WHERE m.id = :id")
    Optional<Member> findByIdForUpdate(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE member SET created_by = NULL, updated_by = NULL WHERE member_id = :id", nativeQuery = true)
    int clearAuditColumns(@Param("id") Long id);

    // github_username 컬럼만 갱신한다. 엔티티 dirty checking은 모든 컬럼을 UPDATE해서 그사이 커밋된 다른 변경을 되돌릴 수 있다.
    // 외부 API 호출을 트랜잭션 밖에서 마친 뒤 짧은 트랜잭션으로 실행되도록 메서드에 트랜잭션을 둔다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Member m SET m.githubUsername = :githubUsername, m.updatedAt = CURRENT_TIMESTAMP WHERE m.id = :id")
    int updateGithubUsername(@Param("id") Long id, @Param("githubUsername") String githubUsername);

    /**
     * 가입 여부 확인용. uk_member_clerk_id가 모든 상태에 적용되므로 상태로 거르지 않는다.
     * 본인 탈퇴는 익명화로 clerkId를 비우므로 조회되지 않고, 강제탈퇴 확정(DELETED)은 clerkId를 유지하므로 조회된다.
     */
    @Query("SELECT COUNT(m) > 0 FROM Member m WHERE m.clerkId = :clerkId")
    boolean existsByClerkIdInAnyStatus(@Param("clerkId") String clerkId);

    @Query("SELECT m.id FROM Member m WHERE m.clerkId = :clerkId AND m.used = 'ACTIVE'")
    Optional<Long> findIdByClerkId(@Param("clerkId") String clerkId);

    List<Member> findByUsedAndScheduledWithdrawalAtBefore(MemberStatus used, LocalDateTime threshold);

    @Query("SELECT m FROM Member m WHERE m.used = 'ACTIVE'")
    List<Member> findAllActive();

    @Query("SELECT m FROM Member m WHERE m.nickname IN :nicknames AND m.used = 'ACTIVE'")
    List<Member> findAllByNicknameIn(@Param("nicknames") List<String> nicknames);
}
