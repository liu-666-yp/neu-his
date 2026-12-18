// Codex 辅助实现。默认队列和 T09 复测共用同一条语句，doctorId 必须来自服务端身份。
package org.openhis.clinic;

public final class ClinicQueueSql {
    private ClinicQueueSql() {}

    // 取本人全部状态。doctor_id 已固定，显式保留首列以匹配复合索引；同秒按挂号 ID 决定顺序。
    public static final String PAGE = """
        SELECT r.id, p.id AS patientId, p.chart_no AS chartNo, p.patient_name AS patientName,
               r.doctor_id AS doctorId, e.display_name AS doctorName, r.status, r.created_at AS createdAt, r.fee
        FROM registration r
        JOIN patient p ON p.id = r.patient_id
        JOIN employee e ON e.id = r.doctor_id
        WHERE r.doctor_id = #{doctorId}
        ORDER BY r.doctor_id, r.created_at DESC, r.id DESC
        LIMIT #{limit} OFFSET #{offset}
        """;
}
