package com.example.taskflow.auth;

import com.example.taskflow.common.exception.UnauthorizedException;
import com.example.taskflow.common.security.JwtProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private SetOperations<String, String> setOperations;

    private ObjectMapper objectMapper;
    private RefreshTokenService refreshTokenService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        JwtProperties props = new JwtProperties(
                "this-is-a-secure-256-bit-minimum-test-secret-key-for-taskflow-jwt-signing",
                "taskflow", 900, 604800
        );
        refreshTokenService = new RefreshTokenService(redisTemplate, objectMapper, props);
    }

    @Test
    void issueNewFamily_storesHashedTokenNotRawToken() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);

        String rawToken = refreshTokenService.issueNewFamily(UUID.randomUUID(), UUID.randomUUID());
        assertThat(rawToken).isNotBlank();

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(keyCaptor.capture(), anyString(), eq(Duration.ofSeconds(604800)));
        assertThat(keyCaptor.getValue())
                .startsWith("auth:refresh:token:")
                .doesNotContain(rawToken);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rotate_whenTokenAlreadyUsed_revokesEntireFamily() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();
        RefreshTokenService.RefreshTokenRecord reusedRecord =
                new RefreshTokenService.RefreshTokenRecord(userId, tenantId, familyId, true, Instant.now());
        String reusedJson = "REUSED:" + objectMapper.writeValueAsString(reusedRecord);

        when(redisTemplate.execute(any(RedisScript.class), anyList())).thenReturn(reusedJson);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.members("auth:refresh:family:" + familyId)).thenReturn(Set.of("hash1", "hash2"));

        assertThatThrownBy(() -> refreshTokenService.rotate("stolen-token"))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("reuse detected");

        ArgumentCaptor<List<String>> deletedKeysCaptor = ArgumentCaptor.forClass(List.class);
        verify(redisTemplate).delete(deletedKeysCaptor.capture());
        assertThat(deletedKeysCaptor.getValue())
                .containsExactlyInAnyOrder("auth:refresh:token:hash1", "auth:refresh:token:hash2");
        verify(redisTemplate).delete("auth:refresh:family:" + familyId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rotate_validToken_issuesNewTokenInSameFamily() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();
        RefreshTokenService.RefreshTokenRecord record =
                new RefreshTokenService.RefreshTokenRecord(userId, tenantId, familyId, false, Instant.now());

        when(redisTemplate.execute(any(RedisScript.class), anyList()))
                .thenReturn(objectMapper.writeValueAsString(record));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(redisTemplate.opsForSet()).thenReturn(setOperations);

        RefreshTokenService.RotationResult result = refreshTokenService.rotate("valid-token");

        assertThat(result.userId()).isEqualTo(userId);
        assertThat(result.tenantId()).isEqualTo(tenantId);
        assertThat(result.familyId()).isEqualTo(familyId);
        assertThat(result.newRefreshToken()).isNotBlank().isNotEqualTo("valid-token");
    }
}
