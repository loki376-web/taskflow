package com.example.taskflow.task;

import com.example.taskflow.common.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OptimisticLockingIntegrationTest extends AbstractIntegrationTest {

    @Test
    void concurrentAndStaleUpdatesReturn409ConflictProblemDetail() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        MvcResult authRes = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "lock-" + suffix + "@test.io",
                                "password", "Str0ngPass!23",
                                "fullName", "Lock Tester",
                                "tenantName", "Lock Org " + suffix
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String token = objectMapper.readTree(authRes.getResponse().getContentAsString()).get("accessToken").asText();

        MvcResult projRes = mockMvc.perform(post("/api/v1/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "Concurrency Project"))))
                .andExpect(status().isCreated())
                .andReturn();
        String projectId = objectMapper.readTree(projRes.getResponse().getContentAsString()).get("id").asText();

        MvcResult taskRes = mockMvc.perform(post("/api/v1/projects/{projectId}/tasks", projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("title", "Initial Title"))))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn();
        JsonNode created = objectMapper.readTree(taskRes.getResponse().getContentAsString());
        String taskId = created.get("id").asText();

        // Simulate two concurrent PATCH requests carrying the same version (0)
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> updateA = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(patch("/api/v1/tasks/{taskId}", taskId)
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "title", "Update From A",
                                        "version", 0
                                ))))
                        .andReturn().getResponse().getStatus();
            };

            Callable<Integer> updateB = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(patch("/api/v1/tasks/{taskId}", taskId)
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "title", "Update From B",
                                        "version", 0
                                ))))
                        .andReturn().getResponse().getStatus();
            };

            Future<Integer> futureA = executor.submit(updateA);
            Future<Integer> futureB = executor.submit(updateB);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<Integer> statuses = List.of(futureA.get(10, TimeUnit.SECONDS), futureB.get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            executor.shutdownNow();
        }

        // Verify stale If-Match header also fails cleanly with RFC 7807 409 ProblemDetail
        mockMvc.perform(patch("/api/v1/tasks/{taskId}", taskId)
                        .header("Authorization", "Bearer " + token)
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "DONE"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPTIMISTIC_LOCK_CONFLICT"));

        // Verify matching If-Match header succeeds and advances version to 2
        mockMvc.perform(patch("/api/v1/tasks/{taskId}", taskId)
                        .header("Authorization", "Bearer " + token)
                        .header(HttpHeaders.IF_MATCH, "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "DONE"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.status").value("DONE"));
    }
}
