// Codex 辅助编写。两个独立线程通过同一真实事务代理竞争同一订单或最后一个号源。
package org.openhis.clinic;

import org.junit.jupiter.api.Test;
import org.openhis.common.security.Actor;
import org.openhis.common.security.ApiProblem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.openhis.clinic.ClinicData.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:clinic_race;MODE=MySQL;LOCK_TIMEOUT=5000")
class ConcurrencyTest {
    private final Actor window = new Actor(1,"window","窗口一","REGISTRATION",1);
    private final Actor doctor = new Actor(2,"doctor1","模拟林医生","DOCTOR",1);
    private final Actor pharmacist = new Actor(6,"pharmacy","药房一","PHARMACY",1);
    @Autowired ClinicService clinic;
    @Autowired JdbcTemplate db;

    private void compete(Runnable command) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier start = new CyclicBarrier(2);
            Callable<Integer> submit = () -> {
                start.await(5,TimeUnit.SECONDS);
                try {
                    command.run();
                    return 200;
                } catch (ApiProblem expected) {
                    return expected.status();
                }
            };
            var a=pool.submit(submit);
            var b=pool.submit(submit);
            assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200,409);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void onlyOnePaymentAndOneStockMovementCommit() throws Exception {
        clinic.diagnosis(doctor,1,new Diagnosis("模拟疾病甲","演示意见"));
        clinic.prescribe(doctor,1,new Orders("DRUG",List.of(
                new Line(11,2,null,null,null,"模拟用法","样例","模拟频次",1))));
        var line=clinic.detail(window,1).orders().get(0);
        assertThat(line.amount()).isEqualByComparingTo("24.70");
        compete(() -> clinic.pay(window,1,new Charge(List.of(line.id()),new BigDecimal("24.70"))));
        compete(() -> clinic.orderAction(pharmacist,1,"dispense",new Action(line.id(),null)));
        assertThat(clinic.detail(window,1).payments()).hasSize(1);
        assertThat(db.queryForObject("SELECT stock FROM drug WHERE id=11",Integer.class)).isEqualTo(198);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM stock_entry WHERE order_id=?",Integer.class,line.id())).isOne();
    }

    @Test
    void onlyOnePatientGetsLastSlot() throws Exception {
        var slot=clinic.schedules(window).stream().filter(s -> s.doctorId()==2).findFirst().orElseThrow();
        int cap=db.queryForObject("SELECT capacity FROM work_schedule WHERE id=?",Integer.class,slot.id());
        db.update("UPDATE work_schedule SET capacity=? WHERE id=?",cap-slot.remaining()+1,slot.id());
        compete(() -> clinic.register(window,new Registration(slot.id(),1L,null,null,null,1,false,null,null,null)));
        assertThat(clinic.schedules(window).stream().filter(s -> s.id()==slot.id()).findFirst()
                .orElseThrow().remaining()).isZero();
    }
}
