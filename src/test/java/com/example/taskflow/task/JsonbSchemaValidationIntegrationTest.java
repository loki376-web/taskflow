package com.example.taskflow.task;

import com.example.taskflow.common.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JsonbSchemaValidationIntegrationTest extends AbstractIntegrationTest {

    @Test
    void customFieldsAreValidatedAndFilterableViaJsonbContainment() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        MvcResult authRes = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "jsonb-" + suffix + "@test.io",
                                "password", "Str0ngPass!23",
                                "fullName", "Schema Owner",
                                "tenantName", "Schema Co " + suffix
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String token = objectMapper.readTree(authRes.getResponse().getContentAsString()).get("accessToken").asText();

        MvcResult projRes = mockMvc.perform(post("/api/v1/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Billing Portal",
                                "customFieldSchema", Map.of(
                                        "priority_score", "number",
                                        "client_email", "string",
                                        "is_billable", "boolean"
                                )
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String projectId = objectMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText();

        // Invalid types and unknown keys -> 400 RFC 7807 ProblemDetail with errors map
        mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Bad Task",
                                "customFields", Map.of(
                                        "priority_score", "not-a-number",
                                        "unknown_field", true
                                )
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors['customFields.priority_score']").exists())
                .andExpect(jsonPath("$.errors['customFields.unknown_field']").exists());

        // Valid billable task
        mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Billable Task",
                                "customFields", Map.of(
                                        "priority_score", 9,
                                        "client_email", "billing@client.test",
                                        "is_billable", true
                                )
                        ))))
                .andExpect(status().isCreated());

        // Valid non-billable task
        mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", "Internal Task",
                                "customFields", Map.of(
                                        "priority_score", 2,
                                        "is_billable", false
                                )
                        ))))
                .andExpect(status().isCreated());

        // Query using dynamic JSONB filter
        mockMvc.perform(get("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .param("custom[is_billable]", "true")
                        .param("custom[priority_score]", "9"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Billable Task"));
    }
}
