// Codex 辅助实现。状态更新绑定本次挂号、明细和原状态，流水唯一键兜底。
package org.openhis.clinic;

import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.util.List;
import static org.openhis.clinic.ClinicData.*;

@Mapper
interface OrderMapper {
    @Select("SELECT id,code,name,spec,price,stock,NULL AS dept FROM drug ORDER BY id")
    List<Item> drugs();
    @Select("SELECT id,code,name,spec,price,NULL AS stock,department_id FROM service_item WHERE kind=#{kind} ORDER BY id")
    List<Item> items(String kind);

    @Insert("""
        INSERT INTO clinic_order(registration_id,record_id,kind,service_id,drug_id,quantity,amount,status,
                                 purpose,body_part,remark)
        VALUES(#{visit},#{record},#{kind},#{serviceId},#{drugId},#{line.quantity},#{amount},'UNPAID',
               #{line.purpose},#{line.bodyPart},#{line.remark})
        """)
    @Options(useGeneratedKeys=true,keyProperty="key.id")
    void open(Key key,long visit,long record,String kind,Long serviceId,Long drugId,Line line,BigDecimal amount);

    @Insert("INSERT INTO exam_application(order_id,department_id) VALUES(#{id},#{dept})")
    void exam(long id, long dept);
    @Insert("INSERT INTO lab_application(order_id,department_id) VALUES(#{id},#{dept})")
    void lab(long id, long dept);
    @Insert("INSERT INTO disposal_application(order_id,department_id) VALUES(#{id},#{dept})")
    void disposal(long id, long dept);
    @Insert("""
        INSERT INTO prescription_line(order_id,record_id,drug_id,usage_text,dose,frequency,days)
        VALUES(#{id},#{record},#{line.itemId},#{line.usage},#{line.dose},#{line.frequency},#{line.days})
        """)
    void prescribe(long id,long record,Line line);

    @Select("""
        SELECT o.id,o.kind,COALESCE(o.service_id,o.drug_id) AS itemId,COALESCE(s.name,d.name) AS itemName,
               o.quantity,o.amount,o.status,o.created_at,
               CASE WHEN #{redact} THEN NULL ELSE o.result_text END AS reportText,
               CASE WHEN #{redact} THEN NULL ELSE o.remark END AS note,
               CASE WHEN #{redact} THEN NULL ELSE o.purpose END AS purposeText,
               CASE WHEN #{redact} THEN NULL ELSE o.body_part END AS part,
               CASE WHEN #{redact} THEN NULL ELSE l.usage_text END AS drugUsage,
               CASE WHEN #{redact} THEN NULL ELSE l.dose END AS doseText,
               CASE WHEN #{redact} THEN NULL ELSE l.frequency END AS freq,
               CASE WHEN #{redact} THEN NULL ELSE l.days END AS dayCount,s.department_id
        FROM clinic_order o LEFT JOIN service_item s ON s.id=o.service_id
        LEFT JOIN drug d ON d.id=o.drug_id LEFT JOIN prescription_line l ON l.order_id=o.id
        WHERE o.registration_id=#{visit} ORDER BY o.created_at DESC,o.id DESC
        """)
    List<Order> orders(long visit, boolean redact);

    @Select("""
        SELECT p.id,p.order_id,p.amount,p.kind,p.created_at FROM payment_entry p
        JOIN clinic_order o ON p.order_id=o.id WHERE o.registration_id=#{visit} ORDER BY p.id DESC
        """)
    List<Payment> payments(long visit);

    @Update("""
        UPDATE clinic_order SET status=#{next},executor_id=COALESCE(#{executor},executor_id),
          reporter_id=COALESCE(#{reporter},reporter_id),result_text=COALESCE(#{result},result_text)
        WHERE registration_id=#{visit} AND id=#{id} AND status=#{expected}
        """)
    int change(long visit,long id,String expected,String next,Long executor,Long reporter,String result);

    @Insert("INSERT INTO payment_entry(order_id,kind,amount,operator_id) VALUES(#{id},#{kind},#{amount},#{actor})")
    void receipt(long id,String kind,BigDecimal amount,long actor);

    @Update("UPDATE drug SET stock=stock+#{delta} WHERE id=#{id} AND stock+#{delta}>=0")
    int stock(long id,int delta);

    @Insert("INSERT INTO stock_entry(order_id,kind,delta,operator_id) VALUES(#{id},#{kind},#{delta},#{actor})")
    void movement(long id,String kind,int delta,long actor);
}
