package com.umc.devine.domain.project.enums;

import lombok.Getter;

import java.util.List;

/**
 * 프로젝트의 라이프사이클 상태.
 * 유저 화면 노출 여부는 이 상태와 분리된 {@code Project.hidden} 플래그가 담당한다.
 */
@Getter
public enum ProjectStatus {
    RECRUITING("모집 중"),
    DEADLINE_PASSED("마감일 지남"), // 마감일이 지났지만 대기 중인 지원·제안이 남아 있음
    CLOSED("마감"),
    IN_PROGRESS("진행 중"),
    COMPLETED("완료"),
    DELETED("삭제됨");

    /** 프로젝트 목록(홈·탐색)에 노출하는 상태. 나열한 순서가 기본 정렬 순서다. */
    public static final List<ProjectStatus> LISTABLE = List.of(RECRUITING, IN_PROGRESS, COMPLETED);

    private final String displayName;

    ProjectStatus(String displayName) {
        this.displayName = displayName;
    }
}