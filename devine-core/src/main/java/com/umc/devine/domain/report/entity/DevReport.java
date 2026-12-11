package com.umc.devine.domain.report.entity;

import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.report.enums.ReportType;
import com.umc.devine.domain.report.enums.ReportVisibility;
import com.umc.devine.domain.ticket.enums.CreditSource;
import com.umc.devine.global.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Getter
@Table(name = "dev_report")
// 잠그지 않는 공개 범위 변경이 읽은 시점의 상태 컬럼으로 만료·완료 처리를 덮어쓰지 않도록 바뀐 컬럼만 UPDATE한다.
@DynamicUpdate
public class DevReport extends BaseEntity {

    private static final String DEFAULT_FAILURE_MESSAGE = "리포트 생성에 실패했습니다.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "dev_report_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "git_repo_id", nullable = false)
    private GitRepoUrl gitRepoUrl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "report_content")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, length = 20)
    @Builder.Default
    private ReportVisibility visibility = ReportVisibility.PUBLIC;

    @Enumerated(EnumType.STRING)
    @Column(name = "report_type", nullable = false, length = 20)
    private ReportType reportType;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Enumerated(EnumType.STRING)
    @Column(name = "credit_source", length = 10)
    private CreditSource creditSource;

    public void updateVisibility(ReportVisibility visibility) {
        this.visibility = visibility;
    }

    public void updateErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public boolean isInProgress() {
        return this.completedAt == null && this.errorMessage == null;
    }

    public void completeReport(String content) {
        this.content = content;
        this.completedAt = LocalDateTime.now();
        this.errorMessage = null;
    }

    // errorMessage가 null이면 진행 중과 구별되지 않아 재환불·중복 생성 차단이 일어난다.
    public void failReport(String errorMessage) {
        this.errorMessage = (errorMessage == null || errorMessage.isBlank()) ? DEFAULT_FAILURE_MESSAGE : errorMessage;
        this.completedAt = null;
    }
}
