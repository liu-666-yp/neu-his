// Codex 辅助实现。仅请求本地模型，不带登录凭据。校验结构和摘录来源后才允许预览。
package org.openhis.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openhis.common.security.ApiProblem;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
class LocalDraftModel {
    private final ObjectMapper json;
    private final URI endpoint;
    private final int timeoutMs;
    private final HttpClient http = HttpClient.newBuilder()
            .proxy(HttpClient.Builder.NO_PROXY)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    LocalDraftModel(ObjectMapper json, @Value("${his.ai.port:18089}") int port,
                    @Value("${his.ai.timeout-ms:10000}") int timeoutMs) {
        this.json = json;
        this.endpoint = URI.create("http://127.0.0.1:" + port + "/v1/chat/completions");
        this.timeoutMs = timeoutMs;
    }

    DraftService.Draft extract(List<String> sentences, DraftService.Source source) {
        try {
            String message = "教学资料：" + source.text() + "\n模拟问诊：" + String.join("\n", sentences)
                    + "\n\n分别提取 chiefComplaint（主要症状及持续时间）和 presentIllness（其余症状细节）。";
            List<?> messages = List.of(
                    Map.of("role", "system", "content", "你是病历摘录助手。每个字段逐字摘录原文的一句，不得添加诊断、处理意见或新内容，不要重复。"),
                    Map.of("role", "user", "content", message));
            var payload = Map.of("model", "his-local", "temperature", 0, "max_tokens", 140,
                    "messages", messages, "response_format", format(sentences));
            String body = post(json.writeValueAsString(payload));
            JsonNode choice = parse(body).path("choices").path(0);
            String content = choice.path("message").path("content").asText("");
            if (content.isBlank()) throw empty();
            if (!"stop".equals(choice.path("finish_reason").asText())) throw invalid();
            JsonNode fields = parse(content);
            String chief = fields.path("chiefComplaint").asText("");
            String illness = fields.path("presentIllness").asText("");
            if (fields.size() != 2 || chief.equals(illness)
                    || !sentences.contains(chief) || !sentences.contains(illness)) throw invalid();
            return new DraftService.Draft(chief, illness);
        } catch (JsonProcessingException ex) {
            throw invalid();
        }
    }

    // 由模型根据检索内容选择每个字段对应的原句，约束解码范围，避免编造新事实。
    private Map<String, ?> format(List<String> sentences) {
        var properties = new LinkedHashMap<String, Object>();
        for (String key : List.of("chiefComplaint", "presentIllness")) {
            properties.put(key, Map.of("type", "string", "enum", sentences));
        }
        var schema = Map.of("type", "object", "properties", properties,
                "required", properties.keySet(), "additionalProperties", false);
        return Map.of("type", "json_schema", "json_schema", Map.of("name", "visit", "strict", true, "schema", schema));
    }

    private JsonNode parse(String body) throws JsonProcessingException {
        if (body.isBlank()) throw empty();
        return json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);
    }

    private String post(String body) {
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            var response = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) throw unavailable();
            return response.body();
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw new ApiProblem(504, "AI_TIMEOUT", "模型响应超时，请手工录入");
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException ex) {
            throw unavailable();
        }
    }

    private static ApiProblem empty() {
        return new ApiProblem(502, "AI_EMPTY", "模型没有返回草稿，请手工录入");
    }

    private static ApiProblem invalid() {
        return new ApiProblem(502, "AI_FORMAT", "草稿未通过原文核对，请手工录入");
    }

    private static ApiProblem unavailable() {
        return new ApiProblem(503, "AI_UNAVAILABLE", "本地模型暂不可用，请手工录入");
    }
}
