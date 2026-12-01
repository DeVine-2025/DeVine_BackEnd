package com.umc.devine.global.validation.validator;

import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.global.validation.annotation.ListableProjectStatuses;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.List;

public class ListableProjectStatusesValidator implements ConstraintValidator<ListableProjectStatuses, List<ProjectStatus>> {

    @Override
    public boolean isValid(List<ProjectStatus> statuses, ConstraintValidatorContext context) {
        if (statuses == null) return true; // 생략하면 노출 가능한 상태 전부
        // "RECRUITING,"처럼 빈 원소가 섞이면 null로 변환돼 들어온다. 허용되지 않는 값으로 본다
        return statuses.stream().allMatch(status -> status != null && ProjectStatus.LISTABLE.contains(status));
    }
}
