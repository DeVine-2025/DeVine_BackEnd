package com.umc.devine.infrastructure.s3;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

import static org.assertj.core.api.Assertions.assertThat;

class S3ConfigTest {

    private static S3Config config(String accessKey, String secretKey) {
        S3Config config = new S3Config();
        ReflectionTestUtils.setField(config, "accessKey", accessKey);
        ReflectionTestUtils.setField(config, "secretKey", secretKey);
        return config;
    }

    @Test
    @DisplayName("정적 키가 둘 다 있으면 정적 자격증명을 쓴다")
    void bothKeys_useStaticCredentials() {
        assertThat(config("AKIAEXAMPLE", "secret").awsCredentialsProvider())
                .isInstanceOf(StaticCredentialsProvider.class);
    }

    @ParameterizedTest
    @CsvSource(value = {"'',''", "AKIAEXAMPLE,''", "'',secret", "NULL,NULL"}, nullValues = "NULL")
    @DisplayName("정적 키가 하나라도 비면 인스턴스 역할을 포함한 기본 자격증명 체인을 쓴다")
    void missingKey_useDefaultChain(String accessKey, String secretKey) {
        assertThat(config(accessKey, secretKey).awsCredentialsProvider())
                .isInstanceOf(DefaultCredentialsProvider.class);
    }
}
