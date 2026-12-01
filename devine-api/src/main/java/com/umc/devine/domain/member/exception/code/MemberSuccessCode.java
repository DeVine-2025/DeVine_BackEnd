package com.umc.devine.domain.member.exception.code;

import com.umc.devine.global.apiPayload.code.BaseSuccessCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum MemberSuccessCode implements BaseSuccessCode {

    BLOCKED(HttpStatus.OK, "MEMBER200_20", "차단했어요."),
    UNBLOCKED(HttpStatus.OK, "MEMBER200_21", "차단을 해제했어요."),

    //FOUND
    FOUND(HttpStatus.OK,
            "MEMBER200_1",
            "성공적으로 사용자를 조회했습니다."),
    UPDATED(HttpStatus.OK,
            "MEMBER200_2",
            "성공적으로 사용자를 업데이트했습니다."),
    FOUND_PROJECT(HttpStatus.OK,
            "MEMBER200_3",
            "성공적으로 사용자의 프로젝트를 조회했습니다."),
    NICKNAME_CHECKED(HttpStatus.OK,
            "MEMBER200_4",
            "닉네임 중복 여부를 확인했습니다."),
    FOUND_TERMS(HttpStatus.OK,
            "MEMBER200_8",
            "성공적으로 이용약관을 조회했습니다."),
    FOUND_REPORT(HttpStatus.OK,
            "MEMBER200_5",
            "성공적으로 리포트를 조회했습니다."),
    FOUND_TECHSTACK(HttpStatus.OK,
            "MEMBER200_6",
            "성공적으로 보유 기술을 조회했습니다."),
    DELETED_TECHSTACK(HttpStatus.OK,
            "MEMBER200_7",
            "성공적으로 보유 기술을 삭제했습니다."),
    // CREATED
    CREATED(HttpStatus.CREATED,
            "MEMBER201_1",
            "성공적으로 사용자를 생성했습니다."),
    CREATED_TECHSTACK(HttpStatus.OK,
            "MEMBER201_2",
            "성공적으로 보유 기술을 생성했습니다."),
    SIGNUP_SUCCESS(HttpStatus.CREATED,
            "MEMBER201_3",
            "회원가입이 완료되었습니다."),
    FOUND_GIT_REPOS(HttpStatus.OK,
            "MEMBER200_9",
            "GitHub 레포지토리 목록을 성공적으로 조회했습니다."),
    FOUND_CONTRIBUTIONS(HttpStatus.OK,
            "MEMBER200_10",
            "GitHub 기여 기록을 성공적으로 조회했습니다."),
    FOUND_WITHDRAWAL_PREVIEW(HttpStatus.OK,
            "MEMBER200_11",
            "탈퇴 미리보기를 조회했습니다."),
    PENDING_MATCHINGS_CANCELED(HttpStatus.OK,
            "MEMBER200_12",
            "대기 중인 지원과 제안을 모두 취소했습니다."),
    WITHDRAWN(HttpStatus.OK,
            "MEMBER200_13",
            "탈퇴가 완료되었습니다."),
    FOUND_GITHUB_LINK_STATUS(HttpStatus.OK,
            "MEMBER200_14",
            "GitHub 연결 상태를 조회했습니다."),
    ;

    private final HttpStatus status;
    private final String code;
    private final String message;
}
