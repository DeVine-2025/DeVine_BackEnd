package com.umc.devine.infrastructure.clerk.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ClerkOAuthTokenResponse {

    private String token;

    // 토큰이 속한 Clerk 외부 계정 ID (eac_xxx). 사용자 조회의 external_accounts[].id와 같은 값
    @JsonProperty("external_account_id")
    private String externalAccountId;

    @JsonProperty("provider")
    private String provider;

    @JsonProperty("public_metadata")
    private Object publicMetadata;

    @JsonProperty("label")
    private String label;

    @JsonProperty("scopes")
    private List<String> scopes;

    @JsonProperty("token_secret")
    private String tokenSecret;
}
