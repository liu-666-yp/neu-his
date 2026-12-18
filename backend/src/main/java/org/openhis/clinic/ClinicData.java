// Codex 辅助实现。请求不接受客户端身份、订单价格、状态或报告人。
package org.openhis.clinic;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

final class ClinicData {
    private ClinicData() {}
    static final class Key { public long id; }

    record Schedule(long id, long doctorId, String doctorName, long departmentId, String departmentName,
                    String level, BigDecimal fee, String period, int remaining) {}
    record Patient(long id, String chartNo, String patientName) {}
    record Registration(long scheduleId, Long patientId, String patientName, String identityNo, String phone,
                        long settlementId, boolean booklet, String gender, LocalDate birthDate, String address) {}
    record Visit(long id, long patientId, String chartNo, String patientName, long doctorId,
                 String doctorName, String status, LocalDateTime createdAt, BigDecimal fee) {}
    record Stats(long total, long waiting, long seen) {}
    record Page(List<Visit> items, long total, long waiting, long seen) {}
    record Notes(String chiefComplaint, String presentIllness, String treatment, String pastHistory,
                 String allergies, String exam, String initialDiagnosis, String advice) {}
    record Diagnosis(String diagnosis, String plan) {}
    record Chart(long id, String chiefComplaint, String presentIllness, String treatment, String pastHistory,
                 String allergies, String exam, String initialDiagnosis, String advice, String diagnosis, String plan) {}
    record Item(long id, String code, String name, String spec, BigDecimal price, Integer stock,
                @JsonIgnore Long departmentId) {}
    record Line(long itemId, int quantity, String purpose, String bodyPart, String remark,
                String usage, String dose, String frequency, Integer days) {}
    record Orders(String kind, List<Line> lines) {}
    record Order(long id, String kind, long itemId, String name, int quantity, BigDecimal amount, String status,
                 LocalDateTime createdAt, String result, String remark, String purpose, String bodyPart,
                 String usage, String dose, String frequency, Integer days, @JsonIgnore Long departmentId) {}
    record Payment(long id, long orderId, BigDecimal amount, String kind, LocalDateTime createdAt) {}
    record Charge(List<Long> orderIds, BigDecimal amount) {}
    record Action(long orderId, String result) {}
    record Detail(Visit visit, Chart record, List<Order> orders, List<Payment> payments) {}
}
