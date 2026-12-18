// Codex 辅助实现。以本机临时 HTTP 服务验证模型边界，登录、归属、查询和序列化走真实应用。
package org.openhis.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhis.common.security.Actor;
import org.openhis.common.security.ApiProblem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:ai_test;MODE=MySQL")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class DraftApiTest {
    static final String PASSWORD = UUID.randomUUID().toString();
    static final String REQUEST = "{\"visitId\":1,\"sampleId\":\"cough\"}";
    static final String MATCH = "{\"chiefComplaint\":\"咳嗽3天\",\"presentIllness\":\"夜间咳嗽明显，偶有少量白痰\"}";
    static HttpServer server;
    static volatile String received;
    static volatile String authorization;
    static volatile String reply;
    static volatile int delayMs;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                if (delayMs > 0) Thread.sleep(delayMs);
                exchange.getResponseBody().write(bytes);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        properties.add("his.ai.port", () -> server.getAddress().getPort());
        for (String account : List.of("DOCTOR1", "DOCTOR2", "PREVIEW")) {
            properties.add("HIS_PASSWORD_" + account, () -> PASSWORD);
        }
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @BeforeEach
    void reset() throws Exception {
        received = null;
        delayMs = 0;
        reply = completion(MATCH);
    }

    private String completion(String content) throws Exception {
        return json.writeValueAsString(Map.of("choices", List.of(Map.of(
                "finish_reason", "stop", "message", Map.of("content", content)))));
    }

    private String login(String user) throws Exception {
        var response = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("username", user, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + json.readTree(response.getContentAsByteArray()).get("token").textValue();
    }

    private ResultActions generate(String bearer, String request) throws Exception {
        return mvc.perform(post("/api/v1/ai/drafts").header("Authorization", bearer)
                .contentType("application/json").content(request));
    }

    @Test
    void retrievesAnExcerptWithoutSendingActualRecordOrWritingIt() throws Exception {
        var original = db.queryForList("SELECT * FROM medical_record ORDER BY id");
        String user = login("doctor1");
        generate(user, REQUEST).andExpect(status().isOk())
                .andExpect(jsonPath("$.visitId").value(1))
                .andExpect(jsonPath("$.source.id").value("H01"))
                .andExpect(jsonPath("$.input").value("咳嗽3天。夜间咳嗽明显，偶有少量白痰。"))
                .andExpect(jsonPath("$.draft.chiefComplaint").value("咳嗽3天"))
                .andExpect(jsonPath("$.draft.presentIllness").value("夜间咳嗽明显，偶有少量白痰"))
                .andExpect(jsonPath("$.draft.diagnosis").doesNotExist());
        assertThat(authorization).isNull();
        assertThat(received).contains("主诉记录咳嗽时长", "夜间咳嗽明显")
                .doesNotContain("模拟样例一", "模拟小宁", "M000001", "doctor1", "visitId", user, PASSWORD);
        reply = completion("{\"chiefComplaint\":\"右踝疼痛1天\",\"presentIllness\":\"昨日运动后出现右踝肿胀，行走时疼痛加重\"}");
        generate(user, REQUEST.replace("cough", "sprain")).andExpect(status().isOk())
                .andExpect(jsonPath("$.source.id").value("H02"))
                .andExpect(jsonPath("$.draft.chiefComplaint").value("右踝疼痛1天"));
        assertThat(received).contains("主诉记录踝痛部位").doesNotContain("咳嗽");
        assertThat(db.queryForList("SELECT * FROM medical_record ORDER BY id")).isEqualTo(original);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM prescription_line", Integer.class)).isZero();
    }

    @Test
    void rejectsWrongRoleAnotherVisitWaitingVisitAndUnapprovedInputBeforeCallingModel() throws Exception {
        String user = login("doctor1");
        generate(login("preview"), REQUEST).andExpect(status().isForbidden());
        generate(login("doctor2"), REQUEST).andExpect(status().isForbidden());
        generate(user, REQUEST.replace(":1", ":2")).andExpect(status().isForbidden());
        generate(login("doctor2"), REQUEST.replace(":1", ":3")).andExpect(status().isForbidden());
        generate(user, REQUEST.replace("cough", "other")).andExpect(status().isBadRequest());
        generate(user, REQUEST.replace("}", ",\"text\":\"ignored\"}")).andExpect(status().isBadRequest());
        assertThat(received).isNull();
    }

    @Test
    void rejectsEmptyMalformedInventedOrAdditionalFieldsAndAllowsRetry() throws Exception {
        String user = login("doctor1");
        reply = completion(" ");
        generate(user, REQUEST).andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_EMPTY"));
        for (String content : List.of("not json", MATCH.replace("咳嗽3天", "不存在的内容"),
                MATCH.replace("}", ",\"diagnosis\":\"sample\"}"), MATCH + "{}")) {
            reply = completion(content);
            generate(user, REQUEST).andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.code").value("AI_FORMAT"));
        }
        reply = completion(MATCH);
        generate(user, REQUEST).andExpect(status().isOk());
    }

    @Test
    void checksVisitAfterGenerationAndStopsSlowBody() {
        var doctor = new Actor(2, "doctor1", "医生", "DOCTOR", 1);
        var active = new AtomicInteger(1);
        DraftMapper visits = (visitId, doctorId) -> active.getAndDecrement();
        var model = new LocalDraftModel(json, server.getAddress().getPort(), 2500);
        var service = new DraftService(visits, model);
        assertThat(assertThrows(ApiProblem.class, () -> service.generate(doctor, 1, "cough")).code())
                .isEqualTo("VISIT_DENIED");
        assertThat(received).isNotNull();
        delayMs = 400;
        var slow = new LocalDraftModel(json, server.getAddress().getPort(), 120);
        var timed = new DraftService((visitId, doctorId) -> 1, slow);
        assertThat(assertThrows(ApiProblem.class, () -> timed.generate(doctor, 1, "cough")).code())
                .isEqualTo("AI_TIMEOUT");
        assertThat(assertThrows(ApiProblem.class, () -> DraftService.retrieve("无匹配资料")).code())
                .isEqualTo("NO_REFERENCE");
    }
}
