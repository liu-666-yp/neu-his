// Codex 辅助编写。用独立空库验证脚本、关联键与失败约束。
package org.openhis;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SchemaTest {
    @Test
    void freshDatabaseSeparatesVisitsAndRejectsInvalidLedger() throws Exception {
        try (var db = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
             var stmt = db.createStatement()) {
            var scripts = new ResourceDatabasePopulator(new ClassPathResource("db/schema.sql"),
                    new ClassPathResource("db/data.sql"));
            scripts.setSqlScriptEncoding("UTF-8");
            scripts.populate(db);
            try (var rs = stmt.executeQuery("""
                SELECT COUNT(DISTINCT r.doctor_id), COUNT(DISTINCT r.id), COUNT(DISTINCT m.id)
                FROM registration r JOIN medical_record m ON m.registration_id=r.id WHERE r.patient_id=1
                """)) {
                assertTrue(rs.next());
                for (int i=1; i<=3; i++) assertEquals(2,rs.getInt(i));
            }
            assertThrows(SQLException.class, () -> stmt.executeUpdate(
                    "INSERT INTO medical_record(registration_id,chief_complaint) VALUES (1,'重复')"));
            assertThrows(SQLException.class, () -> stmt.executeUpdate("UPDATE drug SET stock=-1 WHERE id=11"));
            assertThrows(SQLException.class, () -> stmt.executeUpdate(
                    "INSERT INTO payment_entry(order_id,kind,amount,operator_id) VALUES(999,'CHARGE',1,1)"));
        }
    }
}
