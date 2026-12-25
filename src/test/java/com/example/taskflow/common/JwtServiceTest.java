package com.example.taskflow.common;

import com.example.taskflow.common.security.AuthenticatedUser;
import com.example.taskflow.common.security.JwtProperties;
import com.example.taskflow.common.security.JwtService;
import com.example.taskflow.common.security.Role;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String TEST_SECRET =
            "this-is-a-secure-256-bit-minimum-test-secret-key-for-taskflow-jwt-signing";

    @Test
    void generateAndParseAccessToken_roundTripsClaims() {
        JwtService jwtService = new JwtService(new JwtProperties(TEST_SECRET, "taskflow", 900, 604800));
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        String token = jwtService.generateAccessToken(userId, tenantId, "owner@acme.test", Role.OWNER);
        AuthenticatedUser parsed = jwtService.parseAccessToken(token);

        assertThat(parsed.userId()).isEqualTo(userId);
        assertThat(parsed.tenantId()).isEqualTo(tenantId);
        assertThat(parsed.email()).isEqualTo("owner@acme.test");
        assertThat(parsed.role()).isEqualTo(Role.OWNER);
    }

    @Test
    void parseAccessToken_rejectsDifferentIssuerOrTamperedToken() {
        JwtService issuerA = new JwtService(new JwtProperties(TEST_SECRET, "taskflow-a", 900, 604800));
        JwtService issuerB = new JwtService(new JwtProperties(TEST_SECRET, "taskflow-b", 900, 604800));

        String token = issuerA.generateAccessToken(UUID.randomUUID(), UUID.randomUUID(), "a@b.com", Role.MEMBER);

        assertThatThrownBy(() -> issuerB.parseAccessToken(token))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> issuerA.parseAccessToken(token + "x"))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void constructor_rejectsShortSecret() {
        assertThatThrownBy(() -> new JwtService(new JwtProperties("too-short", "taskflow", 900, 604800)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
