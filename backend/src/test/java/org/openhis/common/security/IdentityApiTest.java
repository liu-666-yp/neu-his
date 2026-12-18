// Codex 辅助实现。仅动态生成本地测试凭据与令牌，不打印请求、响应或持久化这些值。
package org.openhis.common.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:identity_test;MODE=MySQL")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
class IdentityApiTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String ME = "/api/v1/auth/me";
    private static final String PATIENT = "/api/v1/patients/";

    @TestConfiguration(proxyBeanMethods = false)
    static class TestPasswords {
        @Bean
        @Primary
        AccountPasswords syntheticPasswords() {
            return new AccountPasswords(new MockEnvironment()
                    .withProperty("HIS_DEMO_ENABLED", "true")
                    .withProperty("HIS_DEMO_PASSWORD", PASSWORD));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountMapper accounts;
    @Autowired Tokens tokens;
    @Autowired JdbcTemplate db;

    private MockHttpServletRequestBuilder credentials(String name, String password) throws Exception {
        return post(LOGIN).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("username", name, "password", password)));
    }

    private String login(String username) throws Exception {
        var response = mvc.perform(credentials(username, PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.username").value(username))
                .andExpect(jsonPath("$.expiresIn").value(1800))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse();
        JsonNode body = json.readTree(response.getContentAsByteArray());
        return "Bearer " + body.path("token").asText();
    }

    @Test
    void validatesLoginAndDoesNotReuseSession(CapturedOutput output) throws Exception {
        String bearer = login("doctor1");
        mvc.perform(get(ME).header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("DOCTOR")).andExpect(jsonPath("$.id").value(2));
        mvc.perform(get(ME)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post(LOGIN).contentType("application/json").content("{" + PASSWORD))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_INPUT"));
        assertThat(output.getAll().contains(PASSWORD)).isFalse();
        assertThat(output.getAll().contains(bearer.substring(7))).isFalse();
    }

    @Test
    void wrongPasswordAndUnknownUserHaveSameFailureAndLockoutIsBounded() throws Exception {
        String incorrect = UUID.randomUUID().toString();
        for (int i = 0; i < 5; i++) {
            mvc.perform(credentials("admin", incorrect)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_LOGIN"));
        }
        mvc.perform(credentials("admin", PASSWORD)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("LOGIN_LIMIT"));
        mvc.perform(credentials("unknown", incorrect)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_LOGIN"));
        login("doctor1");

        LoginGuard guard = new LoginGuard();
        Instant now = Instant.now();
        for (int i = 0; i < 5; i++) guard.reserve("test", "localhost", now);
        assertThatThrownBy(() -> guard.reserve("test", "other", now.plusSeconds(59)))
                .isInstanceOf(ApiProblem.class);
        guard.reserve("test", "localhost", now.plusSeconds(60));
    }

    @Test
    void noPasswordMeansLoginIsDisabled() {
        var env = new MockEnvironment().withProperty("HIS_DEMO_PASSWORD", PASSWORD);
        IdentityService service = new IdentityService(tokens, accounts, new AccountPasswords(env));
        assertThatThrownBy(() -> service.login("doctor1", PASSWORD, "localhost"))
                .isInstanceOf(ApiProblem.class).hasMessage("未启用教学登录");
    }

    @Test
    void separatePasswordsDoNotAllowCrossLoginOrSharedFallback() {
        String other = UUID.randomUUID().toString();
        var env = new MockEnvironment().withProperty("HIS_PASSWORD_DOCTOR1", PASSWORD)
                .withProperty("HIS_PASSWORD_DOCTOR2", other).withProperty("HIS_DEMO_ENABLED", "true")
                .withProperty("HIS_DEMO_PASSWORD", PASSWORD);
        var service = new IdentityService(tokens, accounts, new AccountPasswords(env));
        assertThat(service.login("doctor1", PASSWORD, "127.0.0.1").user().id()).isEqualTo(2L);
        assertThat(service.login("doctor2", other, "127.0.0.1").user().id()).isEqualTo(3L);
        for (String username : new String[]{"doctor2", "pharmacy"}) {
            assertThatThrownBy(() -> service.login(username, PASSWORD, "127.0.0.1"))
                    .isInstanceOf(ApiProblem.class).hasMessage("账号或密码错误");
        }
    }

    @Test
    void demoLoginAndTokensAreRestrictedToLoopback() throws Exception {
        String bearer = login("doctor1");
        mvc.perform(credentials("doctor1", PASSWORD).with(request -> {
            request.setRemoteAddr("192.0.2.1");
            return request;
        })).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("LOCAL_ONLY"));
        mvc.perform(get(ME).header("Authorization", bearer).with(request -> {
            request.setRemoteAddr("192.0.2.1");
            return request;
        })).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("LOCAL_ONLY"));
    }

    @Test
    @Transactional
    void rejectsEditedExpiredAndStaleTokens() throws Exception {
        String valid = login("doctor1");
        int start = valid.lastIndexOf('.') + 1;
        String edited = valid.substring(0, start) + (valid.charAt(start) == 'A' ? "B" : "A") + valid.substring(start + 1);
        String expired = "Bearer " + tokens.issue(accounts.byId(2L), Instant.now().minusSeconds(3600));
        for (String bad : new String[]{edited, expired, "Bearer ", "Bearer malformed"}) {
            mvc.perform(get(ME).header("Authorization", bad)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
        }
        db.update("UPDATE employee SET department_id = 2 WHERE id = 2");
        mvc.perform(get(ME).header("Authorization", valid)).andExpect(status().isUnauthorized());
        db.update("UPDATE employee SET department_id = 1, enabled = 0 WHERE id = 2");
        mvc.perform(get(ME).header("Authorization", valid)).andExpect(status().isUnauthorized());
        mvc.perform(credentials("doctor1", PASSWORD)).andExpect(status().isUnauthorized());
    }

    @Test
    void deniesPreviewAndPharmacyAccessToRestrictedResources() throws Exception {
        String preview = login("preview");
        mvc.perform(post("/api/v1/clinic/registrations").header("Authorization", preview))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATIENT + 1).header("Authorization", preview)).andExpect(status().isForbidden());
        String pharmacy = login("pharmacy");
        mvc.perform(post("/api/v1/ai/drafts").header("Authorization", pharmacy))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATIENT + 1).header("Authorization", pharmacy)).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/env").header("Authorization", pharmacy)).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void masksPatientFieldsAndChecksDoctorAndPatientOwnership(CapturedOutput output) throws Exception {
        String identity = "DEMO-HIDDEN-1234";
        String phone = "TEST-PHONE-9876";
        db.update("UPDATE patient SET identity_no = ?, phone = ? WHERE id = 1", identity, phone);
        for (String username : new String[]{"patient", "window", "doctor1", "doctor2"}) {
            String bearer = login(username);
            mvc.perform(get(PATIENT + 1).header("Authorization", bearer)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.identityNo").value("****1234"))
                    .andExpect(jsonPath("$.phone").value("****9876"))
                    .andExpect(jsonPath("$.patientName").value(org.hamcrest.Matchers.endsWith("**")))
                    .andExpect(jsonPath("$.medicalRecord").doesNotExist());
            int expected = username.equals("doctor1") || username.equals("patient") ? 404 : 200;
            mvc.perform(get(PATIENT + 2).header("Authorization", bearer)).andExpect(status().is(expected));
        }
        assertThat(output.getAll().contains(identity) || output.getAll().contains(phone)).isFalse();
    }
}
