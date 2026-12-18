// Codex 辅助实现。通过真实登录、HTTP 入口和独立 H2 库核对门诊交接、隔离与回滚。
package org.openhis.clinic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.api.Trigger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:clinic_flow;MODE=MySQL")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClinicFlowTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String BASE = "/api/v1/clinic";
    private static final String WINDOW = "window", MD = "doctor1", OTHER = "doctor2";
    private static final String CHECK = "check", PHARMACY = "pharmacy";
    private static final Map<String, String> NOTES = Map.of(
            "chiefComplaint", "模拟主诉", "presentIllness", "模拟现病史", "treatment", "模拟治疗情况",
            "pastHistory", "教学既往史", "allergies", "模拟过敏史", "exam", "模拟体检",
            "initialDiagnosis", "模拟疾病甲", "advice", "模拟建议");
    private static final Map<String, String> DIAGNOSIS = Map.of("diagnosis", "模拟疾病甲", "plan", "模拟处置");
    private static final Map<String, Object> DRUG = Map.of("kind", "DRUG", "lines", List.of(
            Map.of("itemId", 11, "quantity", 2, "usage", "模拟用法", "dose", "模拟用量",
                    "frequency", "模拟频次", "days", 2, "remark", "测试药品")));
    private final Map<String, String> sessions = new HashMap<>();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry config) {
        for (String user : "window doctor1 doctor2 check lab pharmacy disposal admin patient preview".split(" ")) {
            config.add("HIS_PASSWORD_" + user.toUpperCase(java.util.Locale.ROOT), () -> PASSWORD);
        }
    }

    private String bearer(String account) throws Exception {
        if (!sessions.containsKey(account)) {
            var login = Map.of("username", account, "password", PASSWORD);
            var result = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                            .content(json.writeValueAsBytes(login)))
                    .andExpect(status().isOk()).andReturn().getResponse();
            sessions.put(account, "Bearer " + json.readTree(result.getContentAsByteArray()).required("token").asText());
        }
        return sessions.get(account);
    }

    private JsonNode request(String account, String path, Object data, int... expected) throws Exception {
        var operation = data == null ? get(BASE + path)
                : post(BASE + path).contentType("application/json").content(json.writeValueAsBytes(data));
        var response = mvc.perform(operation.header("Authorization", bearer(account)))
                .andReturn().getResponse();
        JsonNode result = json.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).as("%s %s %s", account, path, result.path("code")).isIn(java.util.Arrays.stream(expected).boxed().toList());
        if (response.getStatus() != 200) {
            assertThat(result.path("code").asText()).isNotBlank();
            assertThat(result.path("message").asText()).isNotBlank();
        }
        return result;
    }

    private JsonNode read(String account, String path) throws Exception {
        return request(account, path, null, 200);
    }

    private JsonNode detail(String account, long visit) throws Exception {
        return read(account, "/visits/" + visit);
    }

    private void action(String account, long visit, String name, Object data, int... errors) throws Exception {
        String path = "/visits/" + visit + "/" + name;
        if (errors.length == 0) {
            assertThat(request(account, path, data, 200).path("ok").asBoolean()).as(path).isTrue();
        } else {
            request(account, path, data, errors);
        }
    }

    private static JsonNode find(JsonNode rows, String field, long id) {
        for (var row : rows) if (row.path(field).asLong() == id) return row;
        throw new AssertionError("未返回 " + field + "=" + id);
    }

    private JsonNode schedule(long doctor) throws Exception {
        return find(read(WINDOW, "/schedules"), "doctorId", doctor);
    }

    private JsonNode register() throws Exception {
        var body = Map.of("scheduleId", schedule(2).required("id").asLong(), "settlementId", 1,
                "booklet", true, "patientName", "模拟联调", "identityNo", "DEMO-" + UUID.randomUUID().toString().substring(0, 8),
                "phone", "13900000042", "gender", "女", "birthDate", "2000-01-01", "address", "模拟街道");
        return request(WINDOW, "/visits", body, 200);
    }

    private long recordedVisit() throws Exception {
        long id = register().required("id").asLong();
        action(MD, id, "accept", Map.of());
        action(MD, id, "record", NOTES);
        return id;
    }

    private static Object exams(int... items) {
        return Map.of("kind", "EXAM", "lines", java.util.Arrays.stream(items).mapToObj(item ->
                Map.of("itemId", item, "quantity", 1, "purpose", "教学核对", "bodyPart", "模拟检查部位", "remark", "")).toList());
    }

    private static Object payment(String amount, long... ids) {
        return Map.of("orderIds", ids, "amount", new BigDecimal(amount));
    }

    private long order(long visit, long itemId) throws Exception {
        return find(detail(WINDOW, visit).required("orders"), "itemId", itemId).required("id").asLong();
    }

    private void assertOrder(long order, String status, int payments) {
        assertThat(db.queryForObject("SELECT status FROM clinic_order WHERE id=?", String.class, order)).isEqualTo(status);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM payment_entry WHERE order_id=?", Integer.class, order))
                .isEqualTo(payments);
    }

    private int stock() {
        return db.queryForObject("SELECT stock FROM drug WHERE id=11", Integer.class);
    }

    @Test
    void registersInCurrentPeriodAndSeparatesReturnVisitFromOriginal() throws Exception {
        JsonNode slot = schedule(2);
        String period = slot.required("period").asText();
        assertThat(period).isIn("AM", "PM");
        assertThat(schedule(3).path("period").asText()).isEqualTo(period);
        long wrongSlot = db.queryForObject("SELECT id FROM work_schedule WHERE doctor_id=2 AND period<>?",
                Long.class, period);
        request(WINDOW, "/visits", Map.of("patientId", 1, "scheduleId", wrongSlot, "settlementId", 1,
                "booklet", false), 400, 409);

        JsonNode patient = register();
        long visit = patient.required("id").asLong();
        assertThat(patient.path("fee").decimalValue()).isEqualByComparingTo("11.00");
        assertThat(patient.path("status").asText()).isEqualTo("WAITING");
        assertThat(schedule(2).required("remaining").asInt()).isEqualTo(slot.required("remaining").asInt() - 1);
        String chart = patient.required("chartNo").asText();
        assertThat(chart).isNotBlank();
        var queue = read(MD, "/visits?page=1&size=1&q=" + chart);
        assertThat(queue.path("items").size()).isEqualTo(1);
        assertThat(queue.at("/items/0/id").asLong()).isEqualTo(visit);
        assertThat(queue.path("waiting").asInt()).isPositive();
        JsonNode index = read(WINDOW, "/patients?q=" + chart);
        assertThat(index.size()).isEqualTo(1);
        assertThat(index.get(0).has("identityNo") || index.get(0).has("phone")).isFalse();

        action(OTHER, visit, "accept", Map.of(), 403, 404);
        action(MD, visit, "accept", Map.of());
        action(MD, visit, "accept", Map.of(), 409);
        action(WINDOW, visit, "cancel", Map.of(), 409);
        action(MD, visit, "orders", exams(1), 400, 409);
        action(MD, visit, "record", NOTES);
        var reopen = detail(MD, visit).required("record");
        NOTES.forEach((key, value) -> assertThat(reopen.path(key).asText()).isEqualTo(value));
        assertThat(detail(WINDOW, visit).path("record").isNull()).isTrue();

        long patientId = patient.required("patientId").asLong();
        var repeat = request(WINDOW, "/visits", Map.of("patientId", patientId, "scheduleId", schedule(3).path("id").asLong(),
                "settlementId", 2, "booklet", false), 200);
        long next = repeat.required("id").asLong();
        assertThat(next).isNotEqualTo(visit);
        assertThat(repeat.path("chartNo").asText()).isEqualTo(chart);
        assertThat(repeat.path("fee").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(read(MD, "/visits?q=" + chart).path("total").asLong()).isOne();
        request(OTHER, "/visits/" + visit, null, 404);
        request(MD, "/visits/" + next, null, 404);
        action(OTHER, visit, "record", NOTES, 403, 404);
        action(WINDOW, next, "cancel", Map.of());
        action(OTHER, next, "accept", Map.of(), 409);
        assertThat(detail(WINDOW, next).at("/visit/status").asText()).isEqualTo("CANCELLED");
        assertThat(detail(MD, visit).required("record")).isEqualTo(reopen);
        assertThat(read(OTHER, "/visits?q=" + chart).path("waiting").asInt()).isZero();
    }

    @Test
    void sameDoctorReopensOnlyTheSelectedRegistrationForARepeatPatient() throws Exception {
        long first = recordedVisit();
        action(MD, first, "diagnosis", Map.of("diagnosis", "模拟疾病甲", "plan", " "), 400);
        action(MD, first, "diagnosis", DIAGNOSIS);
        action(MD, first, "finish", Map.of());
        var previous = detail(MD, first).required("visit");
        var repeat = request(WINDOW, "/visits", Map.of("patientId", previous.required("patientId").asLong(),
                "scheduleId", schedule(2).required("id").asLong(), "settlementId", 1, "booklet", false), 200);
        long next = repeat.required("id").asLong();
        action(MD, next, "accept", Map.of());
        var notes = new HashMap<>(NOTES);
        notes.put("chiefComplaint", "复诊模拟主诉");
        action(MD, next, "record", notes);
        var current = detail(MD, next).required("record");
        assertThat(current.required("chiefComplaint").asText()).isEqualTo("复诊模拟主诉");
        assertThat(current.path("diagnosis").asText("")).isBlank();
        var original = detail(MD, first).required("record");
        assertThat(original.required("chiefComplaint").asText()).isEqualTo("模拟主诉");
        assertThat(original.required("diagnosis").asText()).isEqualTo("模拟疾病甲");
        String filter = "/visits?q=" + previous.required("chartNo").asText() + "&size=1&page=";
        assertThat(read(MD, filter + "1").at("/items/0/id").asLong()).isEqualTo(next);
        assertThat(read(MD, filter + "2").at("/items/0/id").asLong()).isEqualTo(first);
    }

    @Test
    void completesExamAndDrugWithTwoSettlementsAndSeparateRoleViews() throws Exception {
        long id = recordedVisit();
        for (String account : List.of("admin", "patient", "preview")) {
            request(account, "/visits/" + id, null, 403);
        }
        action(MD, id, "orders", DRUG, 409);
        action(MD, id, "orders", exams(1));
        long exam = order(id, 1);
        var one = Map.of("orderId", exam);
        var result = Map.of("orderId", exam, "result", "模拟检查完成");
        action(CHECK, id, "execute", one, 403, 404, 409);
        action(MD, id, "pay", payment("68.50", exam), 403);
        action(WINDOW, id, "pay", payment("68.50", exam));
        action(WINDOW, id, "pay", payment("68.50", exam), 409);
        assertOrder(exam, "PAID", 1);
        action(CHECK, id, "report", result, 409);
        action("lab", id, "execute", one, 403, 404);
        request(PHARMACY, "/visits/" + id, null, 403, 404);
        // 同一检查角色临时调往其他部门，重新登录。队列、详情和执行均不应越科。
        db.update("UPDATE employee SET department_id=1 WHERE username='check'");
        sessions.remove(CHECK);
        try {
            String chart = detail(WINDOW, id).at("/visit/chartNo").asText();
            assertThat(read(CHECK, "/visits?q=" + chart).required("total").asInt()).isZero();
            request(CHECK, "/visits/" + id, null, 403, 404);
            action(CHECK, id, "execute", one, 403, 404);
        } finally {
            db.update("UPDATE employee SET department_id=3 WHERE username='check'");
            sessions.remove(CHECK);
        }
        assertThat(detail(CHECK, id).path("record").isNull()).isTrue();
        action(CHECK, id, "execute", one);
        action(CHECK, id, "execute", one, 409);
        action(WINDOW, id, "refund", one, 409);
        action(CHECK, id, "report", result);
        action(CHECK, id, "report", result, 409);
        assertOrder(exam, "REPORTED", 1);
        assertThat(detail(MD, id).at("/orders/0/result").asText()).isEqualTo("模拟检查完成");
        assertThat(detail(WINDOW, id).toString()).doesNotContain("模拟检查完成", "模拟现病史");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM clinic_order WHERE id=? AND executor_id=4 AND reporter_id=4",
                Integer.class, exam)).isOne();

        action(MD, id, "diagnosis", DIAGNOSIS);
        assertThat(detail(MD, id).at("/record/diagnosis").asText()).isEqualTo("模拟疾病甲");
        action(MD, id, "orders", DRUG);
        long drug = order(id, 11);
        assertThat(db.queryForObject("SELECT amount FROM clinic_order WHERE id=?", BigDecimal.class, drug))
                .isEqualByComparingTo("24.70");
        int before = stock();
        var line = Map.of("orderId", drug);
        action(PHARMACY, id, "dispense", line, 403, 404, 409);
        action(MD, id, "finish", Map.of(), 409);
        assertThat(stock()).isEqualTo(before);
        action(WINDOW, id, "pay", payment("24.70", drug));
        var pharmacy = detail(PHARMACY, id);
        assertThat(pharmacy.path("record").isNull()).isTrue();
        assertThat(pharmacy.required("orders").size()).isOne();
        assertThat(pharmacy.at("/orders/0/id").asLong()).isEqualTo(drug);
        assertThat(detail(CHECK, id).required("orders").size()).isOne();
        action(PHARMACY, id, "dispense", line);
        action(PHARMACY, id, "dispense", line, 409);
        assertThat(stock()).isEqualTo(before - 2);
        assertOrder(drug, "DISPENSED", 1);
        assertThat(detail(WINDOW, id).required("payments").size()).isEqualTo(2);
        assertThat(db.queryForObject("SELECT SUM(amount) FROM payment_entry WHERE order_id IN (?,?)",
                BigDecimal.class, exam, drug)).isEqualByComparingTo("93.20");
        action(MD, id, "finish", Map.of());
        action(MD, id, "record", NOTES, 409);
        assertThat(detail(MD, id).at("/visit/status").asText()).isEqualTo("FINISHED");
    }

    @Test
    void partialPaymentCannotCrossVisitsOrChargeAnIncorrectAmount() throws Exception {
        long id = recordedVisit();
        long other = recordedVisit();
        action(MD, id, "orders", exams(1, 9999), 400, 404);
        assertThat(detail(MD, id).required("orders").size()).isZero();
        action(MD, id, "orders", exams(1, 2));
        action(MD, other, "orders", exams(1));
        long a = order(id, 1), b = order(id, 2), foreign = order(other, 1);
        action(WINDOW, id, "pay", payment("137.00", a, foreign), 400, 403, 404, 409);
        action(WINDOW, id, "pay", payment("137.00", a, a), 400, 409);
        action(WINDOW, id, "pay", payment("100.59", a, b), 409);
        action(WINDOW, id, "pay", payment("68.501", a), 400, 409);
        assertOrder(a, "UNPAID", 0);
        assertOrder(b, "UNPAID", 0);
        assertOrder(foreign, "UNPAID", 0);
        action(WINDOW, id, "pay", payment("32.10", b));
        assertOrder(a, "UNPAID", 0);
        assertOrder(b, "PAID", 1);
        var allowed = detail(CHECK, id).required("orders");
        assertThat(allowed.size()).isOne();
        assertThat(allowed.get(0).path("id").asLong()).isEqualTo(b);
        var line = Map.of("orderId", b);
        action(WINDOW, id, "refund", line);
        action(WINDOW, id, "refund", line, 409);
        action(CHECK, id, "execute", line, 403, 404, 409);
        assertOrder(b, "REFUNDED", 2);
        assertThat(db.queryForObject("SELECT SUM(amount) FROM payment_entry WHERE order_id=?",
                BigDecimal.class, b)).isEqualByComparingTo("0");
    }

    @Test
    void rollbackInsufficientStockAndRequireReturnBeforeRefund() throws Exception {
        long id = recordedVisit();
        action(MD, id, "diagnosis", DIAGNOSIS);
        action(MD, id, "orders", DRUG);
        long drug = order(id, 11);
        var line = Map.of("orderId", drug);
        action(WINDOW, id, "pay", payment("24.70", drug));
        int before = stock();
        db.update("UPDATE drug SET stock=1 WHERE id=11");
        try {
            action(PHARMACY, id, "dispense", line, 409);
            assertThat(stock()).isOne();
            assertOrder(drug, "PAID", 1);
        } finally {
            db.update("UPDATE drug SET stock=? WHERE id=11", before);
        }
        action(PHARMACY, id, "dispense", line);
        action(WINDOW, id, "refund", line, 409);
        action(PHARMACY, id, "return", line);
        action(PHARMACY, id, "return", line, 409);
        action(WINDOW, id, "refund", line);
        action(WINDOW, id, "refund", line, 409);
        assertOrder(drug, "REFUNDED", 2);
        assertThat(stock()).isEqualTo(before);
        assertThat(db.queryForList("SELECT delta FROM stock_entry WHERE order_id=? ORDER BY id", Integer.class, drug))
                .containsExactly(-2, 2);
    }

    // 仅本测试的 H2 内存库使用。第二行插入才抛错，区别于进入事务前的参数校验。
    public static final class RejectSecondCharge implements Trigger {
        static final AtomicInteger attempted = new AtomicInteger();

        @Override
        public void fire(Connection connection, Object[] previous, Object[] next) throws SQLException {
            if (attempted.incrementAndGet() == 2) throw new SQLException("synthetic receipt failure");
        }
    }

    @Test
    void secondReceiptFailureRollsBackFirstReceiptAndBothStates() throws Exception {
        long id = recordedVisit();
        action(MD, id, "orders", exams(1, 2));
        long a = order(id, 1), b = order(id, 2);
        RejectSecondCharge.attempted.set(0);
        db.execute("CREATE TRIGGER fail_receipt BEFORE INSERT ON payment_entry FOR EACH ROW CALL \""
                + RejectSecondCharge.class.getName() + "\"");
        try {
            action(WINDOW, id, "pay", payment("100.60", a, b), 409, 500);
            assertThat(RejectSecondCharge.attempted.get()).isEqualTo(2);
            assertOrder(a, "UNPAID", 0);
            assertOrder(b, "UNPAID", 0);
        } finally {
            db.execute("DROP TRIGGER fail_receipt");
        }
        action(WINDOW, id, "pay", payment("100.60", a, b));
        assertOrder(a, "PAID", 1);
        assertOrder(b, "PAID", 1);
    }
}
