package com.umc.devine.global.util;

// 운영 로그는 서버 밖(CloudWatch Logs)으로 나가므로 개인정보는 가려서 남긴다
public final class LogMasks {

    private LogMasks() {
    }

    public static String email(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
