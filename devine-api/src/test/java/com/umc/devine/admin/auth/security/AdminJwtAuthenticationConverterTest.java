package com.umc.devine.admin.auth.security;

import com.umc.devine.admin.auth.service.AdminAuthorizationService;
import com.umc.devine.admin.entity.Admin;
import com.umc.devine.admin.enums.AdminLevel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class AdminJwtAuthenticationConverterTest {

    @Mock
    private AdminAuthorizationService adminAuthorizationService;

    @InjectMocks
    private AdminJwtAuthenticationConverter converter;

    private Jwt jwt(String sub) {
        return Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(sub)
                .claim("email", "admin@devine.com")
                .claim("name", "관리자")
                .claim("image_url", "https://img.devine.com/admin.png")
                .build();
    }

    @Test
    @DisplayName("관리자면 ROLE_ADMIN과 함께 claim과 관리자 레벨이 AdminPrincipal에 담긴다")
    void convert_admin() {
        given(adminAuthorizationService.resolveAdmin("admin_clerk_1", "admin@devine.com"))
                .willReturn(Optional.of(Admin.builder().clerkId("admin_clerk_1").build()));

        AbstractAuthenticationToken authentication = converter.convert(jwt("admin_clerk_1"));

        AdminPrincipal principal = (AdminPrincipal) authentication.getPrincipal();
        assertThat(principal.getClerkId()).isEqualTo("admin_clerk_1");
        assertThat(principal.getEmail()).isEqualTo("admin@devine.com");
        assertThat(principal.getFullName()).isEqualTo("관리자");
        assertThat(principal.getImageUrl()).isEqualTo("https://img.devine.com/admin.png");
        assertThat(principal.getLevel()).isEqualTo(AdminLevel.ADMIN);

        assertThat(authentication.getName()).isEqualTo("admin_clerk_1");
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_ADMIN");
    }

    @Test
    @DisplayName("관리자가 아니면 권한 없이 레벨이 비어 있는 AdminPrincipal이 된다")
    void convert_nonAdmin() {
        given(adminAuthorizationService.resolveAdmin("user_clerk_1", "admin@devine.com"))
                .willReturn(Optional.empty());

        AbstractAuthenticationToken authentication = converter.convert(jwt("user_clerk_1"));

        AdminPrincipal principal = (AdminPrincipal) authentication.getPrincipal();
        assertThat(principal.getClerkId()).isEqualTo("user_clerk_1");
        assertThat(principal.getLevel()).isNull();
        assertThat(authentication.getAuthorities()).isEmpty();
    }
}
