package com.umc.devine.global.config;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 요청마다 다른 read timeout이 필요한 외부 API 호출용 RestClient 생성기.
 * 여러 번 나눠 호출하는 작업에 전체 제한 시간을 둘 때, 남은 시간만큼만 기다리는 클라이언트를 만든다.
 */
@FunctionalInterface
public interface ExternalApiRestClientFactory {

    RestClient withReadTimeout(Duration readTimeout);

    /** 커넥션 풀(HttpClient)은 공유하고 read timeout만 다른 RestClient를 만든다. */
    static ExternalApiRestClientFactory jdk(Duration connectTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();

        return readTimeout -> {
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(readTimeout);

            return RestClient.builder()
                    .requestFactory(factory)
                    .build();
        };
    }
}
