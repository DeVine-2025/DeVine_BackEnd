package com.umc.devine.global.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.assertj.core.api.Assertions.assertThat;

class ClerkJwtAuthenticationConverterTest {

    private final ClerkJwtAuthenticationConverter converter = new ClerkJwtAuthenticationConverter();

    @Test
    @DisplayName("JWT claim(sub, email, name, image_url)이 ClerkPrincipal에 그대로 담긴다")
    void convert_mapsClaimsToPrincipal() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("user_clerk_1")
                .claim("email", "user@devine.com")
                .claim("name", "유저")
                .claim("image_url", "https://img.devine.com/user.png")
                .build();

        AbstractAuthenticationToken authentication = converter.convert(jwt);

        assertThat(authentication.getPrincipal()).isInstanceOf(ClerkPrincipal.class);
        ClerkPrincipal principal = (ClerkPrincipal) authentication.getPrincipal();
        assertThat(principal.getClerkId()).isEqualTo("user_clerk_1");
        assertThat(principal.getEmail()).isEqualTo("user@devine.com");
        assertThat(principal.getFullName()).isEqualTo("유저");
        assertThat(principal.getImageUrl()).isEqualTo("https://img.devine.com/user.png");

        assertThat(authentication.getName()).isEqualTo("user_clerk_1");
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_USER");
    }

    @Test
    @DisplayName("선택 claim(email, name, image_url)이 없으면 null로 담기고 변환은 성공한다")
    void convert_withoutOptionalClaims() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("user_clerk_2")
                .build();

        ClerkPrincipal principal = (ClerkPrincipal) converter.convert(jwt).getPrincipal();

        assertThat(principal.getClerkId()).isEqualTo("user_clerk_2");
        assertThat(principal.getEmail()).isNull();
        assertThat(principal.getFullName()).isNull();
        assertThat(principal.getImageUrl()).isNull();
    }
}
