package com.example.taskflow.tenant;

import com.example.taskflow.common.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CrossTenantIsolationIntegrationTest extends AbstractIntegrationTest {

    @Test
    void tenantACannotReadUpdateOrDeleteTenantBResources() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String tokenA = registerTenantAndGetAccessToken("owner-a-" + suffix + "@test.io", "Tenant A " + suffix);
        String tokenB = registerTenantAndGetAccessToken("owner-b-" + suffix + "@test.io", "Tenant B " + suffix);

        // Tenant B creates a project and a task
        String projectBId = createProject(tokenB, "Secret B Project", Map.of());
        String taskBId = createTask(tokenB, projectBId, "Confidential B Task", Map.of());

        // Tenant A cannot modify Tenant B's project schema even with a valid UUID
        mockMvc.perform(patch("/api/v1/projects/{projectId}/schema", projectBId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("customFieldSchema", Map.of("hijack", "string")))))
                .andExpect(status().isNotFound());

        // Tenant A cannot list Tenant B's project tasks
        mockMvc.perform(get("/api/v1/projects/{projectId}/tasks", projectBId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        // Tenant A cannot create a task inside Tenant B's project
        mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectBId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("title", "Cross-tenant inject"))))
                .andExpect(status().isNotFound());

        // Tenant A cannot update Tenant B's task even with a valid UUID
        mockMvc.perform(patch("/api/v1/tasks/{taskId}", taskBId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("title", "Tampered"))))
                .andExpect(status().isNotFound());

        // Tenant A cannot delete Tenant B's task
        mockMvc.perform(delete("/api/v1/tasks/{taskId}", taskBId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNotFound());

        // Tenant B still sees its own task untouched
        mockMvc.perform(get("/api/v1/projects/{projectId}/tasks", projectBId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(taskBId))
                .andExpect(jsonPath("$.content[0].title").value("Confidential B Task"));
    }

    private String registerTenantAndGetAccessToken(String email, String tenantName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Str0ngPass!23",
                                "fullName", "Owner User",
                                "tenantName", tenantName
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private String createProject(String token, String name, Map<String, String> schema) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name,
                                "customFieldSchema", schema
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private String createTask(String token, String projectId, String title, Map<String, Object> customFields)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "title", title,
                                "customFields", customFields
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.get("id").asText();
    }
}
