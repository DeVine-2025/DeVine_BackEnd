package com.umc.devine.global.validation.annotation;

import com.umc.devine.global.validation.validator.ListableProjectStatusesValidator;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.*;

/** 프로젝트 목록에 노출할 수 있는 상태(RECRUITING, IN_PROGRESS, COMPLETED)만 허용한다. */
@Documented
@Constraint(validatedBy = ListableProjectStatusesValidator.class)
@Target({ ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
public @interface ListableProjectStatuses {
    String message() default "상태는 RECRUITING, IN_PROGRESS, COMPLETED만 선택할 수 있습니다.";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
