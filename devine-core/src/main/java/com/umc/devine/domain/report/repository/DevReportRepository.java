package com.umc.devine.domain.report.repository;

import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.report.entity.DevReport;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.report.enums.ReportVisibility;
import com.umc.devine.domain.ticket.enums.CreditSource;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface DevReportRepository extends JpaRepository<DevReport, Long> {

    List<DevReport> findAllByGitRepoUrlIn(List<GitRepoUrl> gitRepoUrls);

    @Query("SELECT r FROM DevReport r " +
            "JOIN FETCH r.gitRepoUrl g " +
            "JOIN FETCH g.member " +
            "WHERE g.id = :gitRepoId AND r.reportType = :reportType")
    Optional<DevReport> findByGitRepoIdAndReportTypeWithMember(
            @Param("gitRepoId") Long gitRepoId,
            @Param("reportType") ReportType reportType
    );

    @Query("SELECT r FROM DevReport r " +
            "JOIN FETCH r.gitRepoUrl g " +
            "JOIN FETCH g.member " +
            "WHERE r.id = :reportId")
    Optional<DevReport> findByIdWithMember(@Param("reportId") Long reportId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM DevReport r " +
            "JOIN FETCH r.gitRepoUrl g " +
            "JOIN FETCH g.member " +
            "WHERE r.id = :reportId")
    Optional<DevReport> findByIdWithMemberForUpdate(@Param("reportId") Long reportId);

    /**
     * 진행 중(완료도 실패도 아닌) 리포트만 삭제하고 삭제된 행 수를 반환한다.
     * 이미 완료/실패로 종결된 리포트(동시 콜백이 먼저 처리한 경우 포함)는 삭제하지 않는다.
     * WHERE 조건이 커밋된 상태에 대해 재평가되므로 콜백과의 경쟁에서 안전하다.
     */
    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM DevReport r WHERE r.id IN :ids AND r.completedAt IS NULL AND r.errorMessage IS NULL")
    int deleteInProgressByIdIn(@Param("ids") List<Long> ids);

    @Query("SELECT r.creditSource FROM DevReport r WHERE r.id = :reportId")
    Optional<CreditSource> findCreditSourceById(@Param("reportId") Long reportId);

    @Query("SELECT r.id FROM DevReport r " +
            "WHERE r.reportType = com.umc.devine.domain.report.enums.ReportType.MAIN " +
            "AND r.completedAt IS NULL AND r.errorMessage IS NULL AND r.createdAt < :createdBefore")
    List<Long> findPendingMainReportIdsCreatedBefore(@Param("createdBefore") LocalDateTime createdBefore);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE DevReport r SET r.errorMessage = :errorMessage " +
            "WHERE r.gitRepoUrl.id = :gitRepoId AND r.completedAt IS NULL AND r.errorMessage IS NULL")
    int failPendingByGitRepoUrlId(@Param("gitRepoId") Long gitRepoId, @Param("errorMessage") String errorMessage);


    /**
     * 실패하지 않은(성공 또는 진행 중인) 리포트가 존재하는지 확인
     */
    @Query("SELECT COUNT(r) > 0 FROM DevReport r WHERE r.gitRepoUrl.id = :gitRepoId AND r.errorMessage IS NULL")
    boolean existsActiveReportByGitRepoUrlId(@Param("gitRepoId") Long gitRepoId);

    boolean existsByGitRepoUrlId(Long gitRepoId);

    @Query("SELECT r.id FROM DevReport r WHERE r.gitRepoUrl.member = :member")
    List<Long> findIdsByMember(@Param("member") Member member);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM DevReport r WHERE r.id IN :ids")
    int deleteAllByIdIn(@Param("ids") List<Long> ids);

    @Query("SELECT COUNT(r) FROM DevReport r " +
            "WHERE r.gitRepoUrl.member = :member " +
            "AND r.reportType = com.umc.devine.domain.report.enums.ReportType.MAIN " +
            "AND r.completedAt IS NOT NULL AND r.errorMessage IS NULL")
    long countCompletedMainReportsByMember(@Param("member") Member member);

    @Query("SELECT COUNT(r) > 0 FROM DevReport r " +
            "WHERE r.gitRepoUrl.member = :member " +
            "AND r.completedAt IS NULL AND r.errorMessage IS NULL")
    boolean existsInProgressByMember(@Param("member") Member member);

    /**
     * 활성 리포트가 존재하는 gitRepoId 목록 반환 (배치 조회)
     */
    @Query("SELECT DISTINCT r.gitRepoUrl.id FROM DevReport r WHERE r.gitRepoUrl.id IN :gitRepoIds AND r.errorMessage IS NULL")
    List<Long> findActiveReportGitRepoIds(@Param("gitRepoIds") List<Long> gitRepoIds);

    @Query("SELECT r FROM DevReport r " +
            "JOIN FETCH r.gitRepoUrl g " +
            "WHERE g.member = :member " +
            "AND (:reportType IS NULL OR r.reportType = :reportType) " +
            "ORDER BY r.createdAt DESC")
    List<DevReport> findAllByMemberAndReportType(
            @Param("member") Member member,
            @Param("reportType") ReportType reportType
    );

    @Query(value = "SELECT r FROM DevReport r " +
            "JOIN FETCH r.gitRepoUrl g " +
            "WHERE g.member = :member " +
            "AND (:reportType IS NULL OR r.reportType = :reportType) " +
            "AND r.visibility = :visibility " +
            "ORDER BY r.createdAt DESC",
            countQuery = "SELECT COUNT(r) FROM DevReport r " +
            "JOIN r.gitRepoUrl g " +
            "WHERE g.member = :member " +
            "AND (:reportType IS NULL OR r.reportType = :reportType) " +
            "AND r.visibility = :visibility")
    Page<DevReport> findAllByMemberAndReportTypeAndVisibility(
            @Param("member") Member member,
            @Param("reportType") ReportType reportType,
            @Param("visibility") ReportVisibility visibility,
            Pageable pageable
    );
}
