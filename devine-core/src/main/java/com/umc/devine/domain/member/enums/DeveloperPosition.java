package com.umc.devine.domain.member.enums;

import com.umc.devine.domain.techstack.enums.TechName;

/**
 * 개발자 포지션. 보유 기술스택의 최상위 스택(BACKEND, FRONTEND, INFRA) 기준이다.
 * 개발자 추천, 탐색의 포지션 필터 값으로 쓰며, 허용값 외 값은 요청 바인딩 단계에서 400으로 막는다.
 */
public enum DeveloperPosition {

    BACKEND, FRONTEND, INFRA;

    public TechName toTechName() {
        return TechName.valueOf(name());
    }
}
