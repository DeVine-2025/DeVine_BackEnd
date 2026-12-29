package com.umc.devine.global.apiPayload.handler;

import com.umc.devine.domain.payment.exception.PaymentException;
import com.umc.devine.global.apiPayload.ApiResponse;
import com.umc.devine.global.exception.DomainErrorReason;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GeneralExceptionAdvice {

    // 도메인 예외를 처리
    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ApiResponse<Object>> handleDomainException(DomainException ex) {
        DomainErrorReason reason = ex.getReason();
        if (reason.getStatus().is5xxServerError()) {
            log.error("DomainException 발생 - code: {}, message: {}", reason.getCode(), reason.getMessage(), ex);
        } else {
            log.warn("DomainException 발생 - code: {}, message: {}", reason.getCode(), reason.getMessage());
        }
        // 알람 대상은 서버 쪽 실패(5xx)만. 소유자 불일치는 남의 결제번호로 누구나 일으킬 수 있고, AMOUNT_MISMATCH는 실결제 불일치만 서비스에서 센다
        if (ex instanceof PaymentException && reason.getStatus().is5xxServerError()) {
            log.error("PAYMENT_FAIL code: {}", reason.getCode());
        }

        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, ex.getResult()));
    }

    // 컨트롤러 메서드에서 @Valid 어노테이션을 사용하여 DTO의 유효성 검사를 수행 (400)
    @ExceptionHandler(MethodArgumentNotValidException.class)
    protected ResponseEntity<ApiResponse<Map<String, String>>> handleMethodArgumentNotValidException(
            MethodArgumentNotValidException ex
    ) {
        Map<String, String> errors = new HashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                errors.put(error.getField(), error.getDefaultMessage())
        );

        GeneralErrorReason reason = GeneralErrorReason.VALID_FAIL;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, errors));
    }

    // @RequestParam, @PathVariable의 유효성 검사 실패(ConstraintViolationException) 처리 (400)
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleConstraintViolationException(
            ConstraintViolationException ex
    ) {
        Map<String, String> errors = new HashMap<>();

        ex.getConstraintViolations().forEach(violation -> {
            String fieldPath = violation.getPropertyPath().toString();
            String fieldName = fieldPath.substring(fieldPath.lastIndexOf('.') + 1);

            errors.put(fieldName, violation.getMessage());
        });

        GeneralErrorReason reason = GeneralErrorReason.VALID_FAIL;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, errors));
    }

    // JSON 파싱 실패 또는 잘못된 enum 값 처리 (400)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<String>> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex
    ) {
        String detail;
        Throwable cause = ex.getCause();

        if (cause instanceof InvalidFormatException ife && ife.getTargetType().isEnum()) {
            Object[] enumConstants = ife.getTargetType().getEnumConstants();
            String validValues = Arrays.stream(enumConstants)
                    .map(Object::toString)
                    .collect(Collectors.joining(", "));
            detail = String.format("'%s'은(는) 유효하지 않은 값입니다. 허용 값: [%s]", ife.getValue(), validValues);
            // 사용자가 보낸 값은 개행으로 가짜 로그 줄을 만들 수 있어 응답에만 담는다
            log.warn("[HttpMessageNotReadable] 허용되지 않는 enum 값 - type: {}", ife.getTargetType().getSimpleName());
        } else {
            detail = "요청 본문을 읽을 수 없습니다. JSON 형식을 확인해주세요.";
            log.warn("[HttpMessageNotReadable] {}", detail);
        }

        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, detail));
    }

    // 지원하지 않는 HTTP 메서드 (405)
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<String>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        log.warn("[MethodNotSupported] method: {}, supported: {}", ex.getMethod(), ex.getSupportedHttpMethods());

        GeneralErrorReason reason = GeneralErrorReason.METHOD_NOT_ALLOWED;
        Set<HttpMethod> supported = ex.getSupportedHttpMethods();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(reason.getStatus());
        String detail = null;
        if (supported != null && !supported.isEmpty()) {
            response.allow(supported.toArray(HttpMethod[]::new));
            detail = "허용 메서드: " + supported.stream().map(HttpMethod::name).sorted().collect(Collectors.joining(", "));
        }
        return response.body(ApiResponse.onFailure(reason, detail));
    }

    // 지원하지 않는 Content-Type (415)
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<String>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        List<MediaType> supported = ex.getSupportedMediaTypes();
        log.warn("[MediaTypeNotSupported] contentType: {}, supported: {}", ex.getContentType(), supported);

        GeneralErrorReason reason = GeneralErrorReason.UNSUPPORTED_MEDIA_TYPE;
        String detail = null;
        if (!supported.isEmpty()) {
            detail = "지원 Content-Type: " + supported.stream().map(MediaType::toString).collect(Collectors.joining(", "));
        }
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, detail));
    }

    // 필수 요청 헤더(@RequestHeader) 누락 (400)
    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiResponse<String>> handleMissingHeader(MissingRequestHeaderException ex) {
        String detail = String.format("필수 요청 헤더 '%s'이(가) 없습니다.", ex.getHeaderName());
        log.warn("[MissingHeader] {}", detail);

        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, detail));
    }

    // 필수 요청 파라미터(@RequestParam) 누락 (400)
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<String>> handleMissingParameter(MissingServletRequestParameterException ex) {
        String detail = String.format("필수 요청 파라미터 '%s'이(가) 없습니다.", ex.getParameterName());
        log.warn("[MissingParameter] {}", detail);

        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, detail));
    }

    // @RequestParam, @PathVariable 값을 대상 타입으로 변환하지 못한 경우 (400)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<String>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        // 예외 메시지에는 변환 대상 클래스 이름 등이 담기므로 파라미터 이름만 응답한다.
        String detail = String.format("요청 파라미터 '%s'의 값이 올바르지 않습니다.", ex.getName());
        Class<?> requiredType = ex.getRequiredType();
        if (requiredType != null && requiredType.isEnum()) {
            String validValues = Arrays.stream(requiredType.getEnumConstants())
                    .map(Object::toString)
                    .collect(Collectors.joining(", "));
            detail += String.format(" 허용 값: [%s]", validValues);
        }
        log.warn("[TypeMismatch] {}", detail);

        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, detail));
    }

    // 매핑된 핸들러도 정적 리소스도 없는 경로 (404)
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<String>> handleNoResourceFound(NoResourceFoundException ex) {
        log.warn("[NoResourceFound] {} {}", ex.getHttpMethod(), ex.getResourcePath());

        GeneralErrorReason reason = GeneralErrorReason.NOT_FOUND;
        return ResponseEntity.status(reason.getStatus())
                .body(ApiResponse.onFailure(reason, null));
    }

    // 그 외의 정의되지 않은 모든 예외 처리 (500)
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<String>> handleException(Exception ex) {
        log.error("Unhandled Exception 발생 - type: {}, message: {}", ex.getClass().getName(), ex.getMessage(), ex);

        GeneralErrorReason reason = GeneralErrorReason.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(reason.getStatus())
                // 예외 메시지에는 SQL, 제약 이름, 내부 ID 등이 담길 수 있어 응답에는 넣지 않고 위 로그에만 남긴다.
                .body(ApiResponse.onFailure(reason, null));
    }
}
