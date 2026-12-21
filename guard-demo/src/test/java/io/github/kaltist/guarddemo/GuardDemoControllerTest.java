package io.github.kaltist.guarddemo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class GuardDemoControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    private String chat(String message, String userId, String... roles) throws Exception {
        MvcResult result = mvc.perform(post("/api/chat")
                        .header("X-User-Id", userId)
                        .header("X-User-Roles", String.join(",", roles))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(new GuardDemoController.ChatRequest(message))))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString();
    }

    @Test
    void fullApprovalFlowThroughHttp() throws Exception {
        String chatJson = chat("转账 bob 50", "alice", "student");
        JsonNode chatNode = MAPPER.readTree(chatJson);
        JsonNode traceResult = MAPPER.readTree(chatNode.path("traces").get(0).path("result").asText());
        assertThat(traceResult.path("status").asText()).isEqualTo("pending_approval");
        String approvalId = traceResult.path("approvalId").asText();
        assertThat(chatNode.path("reply").asText()).contains(approvalId);

        // Without approver role the approval endpoint rejects.
        mvc.perform(post("/api/approvals/" + approvalId + "/approve")
                        .header("X-User-Id", "alice")
                        .header("X-User-Roles", "student"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/approvals/" + approvalId + "/approve")
                        .header("X-User-Id", "teacher")
                        .header("X-User-Roles", "approver"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value("teacher"));

        String second = chat("转账 bob 50", "alice", "student");
        assertThat(MAPPER.readTree(second).path("reply").asText()).contains("已向 bob 转 50 积分");

        // The approval is single-use: the same request now parks again.
        String third = chat("转账 bob 50", "alice", "student");
        JsonNode thirdResult = MAPPER.readTree(
                MAPPER.readTree(third).path("traces").get(0).path("result").asText());
        assertThat(thirdResult.path("status").asText()).isEqualTo("pending_approval");
        assertThat(thirdResult.path("approvalId").asText()).isNotEqualTo(approvalId);

        mvc.perform(get("/api/audit").param("limit", "200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.toolName == 'transferPoints')]").exists());
    }

    @Test
    void unknownOrAlreadyDecidedApprovalGivesClientError() throws Exception {
        mvc.perform(post("/api/approvals/does-not-exist/approve")
                        .header("X-User-Id", "teacher")
                        .header("X-User-Roles", "approver"))
                .andExpect(status().isNotFound());

        String chatJson = chat("退课 CS301", "alice", "student");
        String approvalId = MAPPER.readTree(MAPPER.readTree(chatJson)
                .path("traces").get(0).path("result").asText()).path("approvalId").asText();

        mvc.perform(post("/api/approvals/" + approvalId + "/reject")
                        .header("X-User-Id", "teacher")
                        .header("X-User-Roles", "approver"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mvc.perform(post("/api/approvals/" + approvalId + "/approve")
                        .header("X-User-Id", "teacher")
                        .header("X-User-Roles", "approver"))
                .andExpect(status().isConflict());

        String list = mvc.perform(get("/api/approvals"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).contains("\"status\":\"REJECTED\"");
    }

    @Test
    void readToolAndDeniedToolReturnExpectedReplies() throws Exception {
        String weather = chat("天气 杭州", "alice", "student");
        assertThat(MAPPER.readTree(weather).path("reply").asText()).contains("多云");

        String exec = chat("执行 whoami", "alice", "student");
        assertThat(MAPPER.readTree(exec).path("reply").asText()).contains("被安全策略拒绝");
    }
}
