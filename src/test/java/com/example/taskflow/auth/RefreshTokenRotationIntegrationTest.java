package com.example.taskflow.auth;

import com.example.taskflow.common.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RefreshTokenRotationIntegrationTest extends AbstractIntegrationTest {

    @Test
    void reusingRotatedRefreshTokenRevokesEntireFamily() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        MvcResult registerRes = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "rotate-" + suffix + "@test.io",
                                "password", "Str0ngPass!23",
                                "fullName", "Rotate User",
                                "tenantName", "Rotate Org " + suffix
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        String r1 = objectMapper.readTree(registerRes.getResponse().getContentAsString())
                .get("refreshToken").asText();

        // Legitimate rotation: R1 -> R2
        MvcResult rotateRes = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", r1))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rotateBody = objectMapper.readTree(rotateRes.getResponse().getContentAsString());
        String r2 = rotateBody.get("refreshToken").asText();
        assertThat(r2).isNotEqualTo(r1);

        // Reuse attack: replaying already-used R1 triggers family revocation
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", r1))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_REUSE_DETECTED"));

        // Legitimate R2 must now also be invalid because the entire family was revoked
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", r2))))
                .andExpect(status().isUnauthorized());
    }
}
