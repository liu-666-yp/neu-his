// Codex 辅助实现。查询和计数复用岗位可见范围，避免从总数推断其他医生的病人。
package org.openhis.clinic;

import org.apache.ibatis.annotations.*;
import org.openhis.common.security.Actor;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static org.openhis.clinic.ClinicData.*;

@Mapper
interface VisitMapper {
    @Select("""
        SELECT s.id, e.id AS doctorId, e.display_name, d.id AS departmentId, d.dept_name, l.level_name, l.fee, s.period,
          s.capacity-(SELECT COUNT(*) FROM registration r
                      WHERE r.schedule_id=s.id AND r.visit_date=#{day} AND r.status!='CANCELLED') AS remaining
        FROM work_schedule s JOIN employee e ON e.id=s.doctor_id
        JOIN department d ON d.id=e.department_id JOIN registration_level l ON l.id=s.level_id
        WHERE e.enabled=1 AND e.role_code='DOCTOR' AND d.delmark=1 AND s.period=#{period} ORDER BY s.id
        """)
    List<Schedule> schedules(LocalDate day, String period);

    @Select("SELECT id FROM work_schedule WHERE id=#{id} FOR UPDATE")
    Long lockSlot(long id);

    @Select("SELECT id FROM registration WHERE id=#{id} FOR UPDATE")
    Long lockVisit(long id);

    @Select("""
        SELECT id, chart_no, patient_name FROM patient
        WHERE LOCATE(#{q},patient_name)>0 OR LOCATE(#{q},chart_no)>0 ORDER BY id DESC LIMIT 50
        """)
    List<Patient> patients(String q);

    @Select("SELECT id FROM patient WHERE id=#{id}")
    Long patientId(long id);

    @Insert("""
        INSERT INTO patient(chart_no,patient_name,identity_no,phone,gender,birth_date,address)
        VALUES(#{chart},#{p.patientName},#{p.identityNo},#{p.phone},#{p.gender},#{p.birthDate},#{p.address})
        """)
    @Options(useGeneratedKeys=true,keyProperty="key.id")
    void addPatient(Key key, Registration p, String chart);

    @Insert("""
        INSERT INTO registration(patient_id,doctor_id,schedule_id,settlement_id,visit_date,booklet,fee,status)
        VALUES(#{patient},#{s.doctorId},#{s.id},#{p.settlementId},#{day},#{p.booklet},#{fee},'WAITING')
        """)
    @Options(useGeneratedKeys=true,keyProperty="key.id")
    void register(Key key, long patient, Schedule s, Registration p, LocalDate day, BigDecimal fee);

    String COLUMNS = """
        SELECT r.id, p.id AS patientId, p.chart_no, p.patient_name, r.doctor_id,
               e.display_name, r.status, r.created_at, r.fee
        """;
    String SCOPE = """
        FROM registration r JOIN patient p ON p.id=r.patient_id JOIN employee e ON e.id=r.doctor_id
        WHERE (#{a.role}='REGISTRATION' OR (#{a.role}='DOCTOR' AND r.doctor_id=#{a.id})
            OR EXISTS (SELECT 1 FROM clinic_order o LEFT JOIN service_item si ON si.id=o.service_id
                       WHERE o.registration_id=r.id AND o.status NOT IN ('UNPAID','REFUNDED')
                         AND ((#{a.role}='PHARMACY' AND o.kind='DRUG') OR
                             (si.department_id=#{a.departmentId} AND
                                ((#{a.role}='CHECK' AND o.kind='EXAM')
                                OR (#{a.role}='LAB' AND o.kind='LAB')
                                OR (#{a.role}='DISPOSAL' AND o.kind='DISPOSAL'))))))
        """;
    String FILTER = " AND (#{q}='' OR LOCATE(#{q},p.chart_no)>0 OR LOCATE(#{q},p.patient_name)>0) ";

    @Select(COLUMNS + SCOPE + " AND r.id=#{id}")
    Visit visible(Actor a, long id);

    @Select(COLUMNS + SCOPE + FILTER + "ORDER BY r.created_at DESC,r.id DESC LIMIT #{limit} OFFSET #{offset}")
    List<Visit> list(Actor a, String q, int limit, int offset);

    @Select(ClinicQueueSql.PAGE)
    List<Visit> doctorPage(@Param("doctorId") long doctorId,@Param("limit") int limit,@Param("offset") int offset);

    @Select("""
        SELECT COUNT(*), COUNT(CASE WHEN r.status='WAITING' THEN 1 END),
               COUNT(CASE WHEN r.status IN ('ACTIVE','FINISHED') THEN 1 END)
        """ + SCOPE + FILTER)
    Stats stats(Actor a, String q);

    @Update("UPDATE registration SET status=#{next} WHERE id=#{id} AND status=#{expected}")
    int transition(long id, String expected, String next);

    @Select("""
        SELECT id,chief_complaint,present_illness,treatment,past_history,allergies,exam,initial_diagnosis,
               advice,diagnosis,plan_text FROM medical_record WHERE registration_id=#{visit}
        """)
    Chart chart(long visit);

    @Insert("""
        INSERT INTO medical_record(registration_id,chief_complaint,present_illness,treatment,
          past_history,allergies,exam,initial_diagnosis,advice)
        VALUES(#{visit},#{n.chiefComplaint},#{n.presentIllness},#{n.treatment},#{n.pastHistory},
          #{n.allergies},#{n.exam},#{n.initialDiagnosis},#{n.advice})
        """)
    void createNotes(long visit, Notes n);

    @Update("""
        UPDATE medical_record SET chief_complaint=#{n.chiefComplaint},present_illness=#{n.presentIllness},
          treatment=#{n.treatment},past_history=#{n.pastHistory},allergies=#{n.allergies},exam=#{n.exam},
          initial_diagnosis=#{n.initialDiagnosis},advice=#{n.advice} WHERE registration_id=#{visit}
        """)
    void updateNotes(long visit, Notes n);

    @Update("UPDATE medical_record SET diagnosis=#{d.diagnosis},plan_text=#{d.plan} WHERE id=#{record}")
    void diagnose(long record, Diagnosis d);

    @Delete("DELETE FROM record_disease WHERE record_id=#{record}")
    void clearDisease(long record);

    @Insert("INSERT INTO record_disease(record_id,disease_id) SELECT #{record},id FROM disease WHERE name=#{name}")
    void linkDisease(long record, String name);
}
