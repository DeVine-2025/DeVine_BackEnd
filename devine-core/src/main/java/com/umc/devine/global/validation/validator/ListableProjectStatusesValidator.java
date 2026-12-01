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
        return ProjectStatus.LISTABLE.containsAll(statuses);
    }
}
