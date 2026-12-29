package com.umc.devine.global.handler;

import com.umc.devine.global.apiPayload.ApiResponse;
import com.umc.devine.global.exception.DomainErrorReason;
import com.umc.devine.global.exception.DomainException;
import com.umc.devine.global.exception.GeneralErrorReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class RealtimeExceptionAdvice {

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ApiResponse<Void>> handleDomainException(DomainException ex) {
        DomainErrorReason reason = ex.getReason();
        if (reason.getStatus().is5xxServerError()) {
            log.error("DomainException - code: {}, message: {}", reason.getCode(), reason.getMessage(), ex);
        } else {
            log.warn("DomainException - code: {}, message: {}", reason.getCode(), reason.getMessage());
        }
        return failure(reason)
                .body(ApiResponse.onFailure(reason, null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new HashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                errors.put(error.getField(), error.getDefaultMessage())
        );
        GeneralErrorReason reason = GeneralErrorReason.VALID_FAIL;
        return failure(reason)
                .body(ApiResponse.onFailure(reason, errors));
    }

    // 본문 JSON을 읽지 못한 경우 (400)
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<String>> handleHttpMessageNotReadable(HttpMessageNotReadableException ex) {
        // 파서 메시지에는 사용자가 보낸 값이 그대로 담겨 개행으로 가짜 로그 줄을 만들 수 있다
        log.warn("[HttpMessageNotReadable] {}", ex.getMostSpecificCause().getClass().getSimpleName());
        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return failure(reason)
                // 예외 메시지에는 파서 내부 정보와 대상 클래스 이름이 담기므로 고정 문구만 응답한다.
                .body(ApiResponse.onFailure(reason, "요청 본문을 읽을 수 없습니다. JSON 형식을 확인해주세요."));
    }

    // @RequestParam, @PathVariable 값을 대상 타입으로 변환하지 못한 경우 (400)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<String>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        // 예외 메시지에는 변환 대상 클래스 이름 등이 담기므로 파라미터 이름만 응답한다.
        String detail = String.format("요청 파라미터 '%s'의 값이 올바르지 않습니다.", ex.getName());
        log.warn("[TypeMismatch] {}", detail);
        GeneralErrorReason reason = GeneralErrorReason.BAD_REQUEST;
        return failure(reason)
                .body(ApiResponse.onFailure(reason, detail));
    }

    // 지원하지 않는 HTTP 메서드 (405)
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<String>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        log.warn("[MethodNotSupported] method: {}, supported: {}", ex.getMethod(), ex.getSupportedHttpMethods());
        GeneralErrorReason reason = GeneralErrorReason.METHOD_NOT_ALLOWED;
        Set<HttpMethod> supported = ex.getSupportedHttpMethods();
        ResponseEntity.BodyBuilder response = failure(reason);
        String detail = null;
        if (supported != null && !supported.isEmpty()) {
            response.allow(supported.toArray(HttpMethod[]::new));
            detail = "허용 메서드: " + supported.stream().map(HttpMethod::name).sorted().collect(Collectors.joining(", "));
        }
        return response.body(ApiResponse.onFailure(reason, detail));
    }

    // 매핑된 핸들러도 정적 리소스도 없는 경로 (404)
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
        log.warn("[NoResourceFound] {} {}", ex.getHttpMethod(), ex.getResourcePath());
        GeneralErrorReason reason = GeneralErrorReason.NOT_FOUND;
        return failure(reason)
                .body(ApiResponse.onFailure(reason, null));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<String>> handleException(Exception ex) {
        log.error("Unhandled Exception - type: {}, message: {}", ex.getClass().getName(), ex.getMessage(), ex);
        GeneralErrorReason reason = GeneralErrorReason.INTERNAL_SERVER_ERROR;
        return failure(reason)
                // 예외 메시지에는 SQL, 제약 이름, 내부 ID 등이 담길 수 있어 응답에는 넣지 않고 위 로그에만 남긴다.
                .body(ApiResponse.onFailure(reason, null));
    }

    /**
     * 오류 응답은 요청의 Accept 헤더와 무관하게 JSON으로 고정한다.
     * Content-Type을 정해 두지 않으면 Accept: text/event-stream(SSE 구독)처럼 JSON을 받지 않는
     * 요청에서 본문 변환이 실패한다. 그러면 Spring이 아는 예외는 상태 코드만 맞고 본문이 비며,
     * 도메인 예외처럼 Spring이 모르는 예외는 본문 없는 500이 나간다.
     */
    private static ResponseEntity.BodyBuilder failure(DomainErrorReason reason) {
        return ResponseEntity.status(reason.getStatus())
                .contentType(MediaType.APPLICATION_JSON);
    }
}
