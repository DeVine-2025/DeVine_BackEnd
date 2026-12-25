package com.umc.devine.global.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMasksTest {

    @Test
    @DisplayName("이메일은 첫 글자와 도메인만 남긴다")
    void masksEmail() {
        assertThat(LogMasks.email("hong.gildong@example.com")).isEqualTo("h***@example.com");
        assertThat(LogMasks.email("a@b.kr")).isEqualTo("a***@b.kr");
    }

    @Test
    @DisplayName("이메일 형식이 아니면 전부 가리고, null은 그대로 둔다")
    void masksMalformed() {
        assertThat(LogMasks.email("not-an-email")).isEqualTo("***");
        assertThat(LogMasks.email("@example.com")).isEqualTo("***");
        assertThat(LogMasks.email(null)).isNull();
    }
}
