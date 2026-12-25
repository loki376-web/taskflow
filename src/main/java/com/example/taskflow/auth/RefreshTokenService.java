package com.example.taskflow.auth;

import com.example.taskflow.common.exception.UnauthorizedException;
import com.example.taskflow.common.security.JwtProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Redis-backed opaque refresh token store supporting family tracking and reuse detection.
 * Raw tokens are never stored in Redis; only SHA-256 digests are persisted.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final String TOKEN_KEY_PREFIX = "auth:refresh:token:";
    private static final String FAMILY_KEY_PREFIX = "auth:refresh:family:";
    private static final String REUSED_PREFIX = "REUSED:";
    private static final int TOKEN_BYTES = 32;

    /**
     * Atomically checks whether a refresh token has already been used and marks it used.
     * Prevents race conditions during concurrent refresh calls.
     */
    private static final DefaultRedisScript<String> CONSUME_TOKEN_SCRIPT = new DefaultRedisScript<>(
            """
            local val = redis.call('GET', KEYS[1])
            if not val then
                return nil
            end
            if string.find(val, '"used":true', 1, true) then
                return 'REUSED:' .. val
            end
            local updated = string.gsub(val, '"used":false', '"used":true', 1)
            redis.call('SET', KEYS[1], updated, 'KEEPTTL')
            return val
            """,
            String.class
    );

    private final SecureRandom secureRandom = new SecureRandom();
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration refreshTtl;

    public RefreshTokenService(StringRedisTemplate redisTemplate,
                               ObjectMapper objectMapper,
                               JwtProperties jwtProperties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.refreshTtl = Duration.ofSeconds(jwtProperties.refreshExpirationSeconds());
    }

    public String issueNewFamily(UUID userId, UUID tenantId) {
        UUID familyId = UUID.randomUUID();
        return storeToken(userId, tenantId, familyId);
    }

    public RotationResult rotate(String rawToken) {
        String tokenHash = hashToken(rawToken);
        String tokenKey = TOKEN_KEY_PREFIX + tokenHash;

        String result = redisTemplate.execute(CONSUME_TOKEN_SCRIPT, List.of(tokenKey));
        if (result == null) {
            throw new UnauthorizedException("INVALID_REFRESH_TOKEN", "Invalid or expired refresh token");
        }

        if (result.startsWith(REUSED_PREFIX)) {
            RefreshTokenRecord reused = deserialize(result.substring(REUSED_PREFIX.length()));
            revokeFamilyById(reused.familyId());
            log.warn("Refresh token reuse detected for userId={} familyId={}; entire family revoked",
                    reused.userId(), reused.familyId());
            throw new UnauthorizedException("REFRESH_TOKEN_REUSE_DETECTED",
                    "Refresh token reuse detected. All sessions in this token family have been revoked.");
        }

        RefreshTokenRecord current = deserialize(result);
        String nextRawToken = storeToken(current.userId(), current.tenantId(), current.familyId());
        return new RotationResult(current.userId(), current.tenantId(), current.familyId(), nextRawToken);
    }

    public void revokeFamilyByToken(String rawToken) {
        String tokenKey = TOKEN_KEY_PREFIX + hashToken(rawToken);
        String json = redisTemplate.opsForValue().get(tokenKey);
        if (json == null) {
            return;
        }
        RefreshTokenRecord record = deserialize(json);
        revokeFamilyById(record.familyId());
    }

    public void revokeFamilyById(UUID familyId) {
        String familyKey = FAMILY_KEY_PREFIX + familyId;
        Set<String> tokenHashes = redisTemplate.opsForSet().members(familyKey);
        if (tokenHashes != null && !tokenHashes.isEmpty()) {
            List<String> keysToDelete = tokenHashes.stream()
                    .map(hash -> TOKEN_KEY_PREFIX + hash)
                    .toList();
            redisTemplate.delete(keysToDelete);
        }
        redisTemplate.delete(familyKey);
    }

    private String storeToken(UUID userId, UUID tenantId, UUID familyId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String tokenHash = hashToken(rawToken);

        RefreshTokenRecord record = new RefreshTokenRecord(userId, tenantId, familyId, false, Instant.now());
        String tokenKey = TOKEN_KEY_PREFIX + tokenHash;
        String familyKey = FAMILY_KEY_PREFIX + familyId;

        redisTemplate.opsForValue().set(tokenKey, serialize(record), refreshTtl);
        redisTemplate.opsForSet().add(familyKey, tokenHash);
        redisTemplate.expire(familyKey, refreshTtl);

        return rawToken;
    }

    private String serialize(RefreshTokenRecord record) {
        try {
            return objectMapper.writeValueAsString(record);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize refresh token record", ex);
        }
    }

    private RefreshTokenRecord deserialize(String json) {
        try {
            return objectMapper.readValue(json, RefreshTokenRecord.class);
        } catch (JsonProcessingException ex) {
            throw new UnauthorizedException("INVALID_REFRESH_TOKEN", "Corrupted refresh token metadata");
        }
    }

    public static String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    public record RefreshTokenRecord(
            UUID userId,
            UUID tenantId,
            UUID familyId,
            boolean used,
            Instant createdAt
    ) {
    }

    public record RotationResult(
            UUID userId,
            UUID tenantId,
            UUID familyId,
            String newRefreshToken
    ) {
    }
}
