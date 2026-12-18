// Codex 辅助实现。所有业务写入先锁本次挂号，再读取当前状态。金额由服务端重算。
package org.openhis.clinic;

import org.openhis.common.security.Actor;
import org.openhis.common.security.ApiProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static org.openhis.clinic.ClinicData.*;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class ClinicService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Map<String,String> TASKS = Map.of(
            "CHECK","EXAM", "LAB","LAB", "DISPOSAL","DISPOSAL", "PHARMACY","DRUG");
    private final VisitMapper visits;
    private final OrderMapper orders;

    ClinicService(VisitMapper visits, OrderMapper orders) {
        this.visits = visits;
        this.orders = orders;
    }

    private static void role(Actor a, String name) {
        if (!name.equals(a.role())) throw new ApiProblem(403,"FORBIDDEN","当前角色无权执行此操作");
    }
    private static void check(boolean valid) {
        if (!valid) throw new ApiProblem(400,"BAD_INPUT","请核对必填项、编号、数量和字段长度");
    }
    private static void require(boolean valid) {
        if (!valid) throw new ApiProblem(409,"STATE_CONFLICT","当前状态不允许此操作");
    }
    private static ApiProblem missing() {
        return new ApiProblem(404,"NOT_FOUND","记录不存在或不可见");
    }
    private static boolean filled(String text, int limit) {
        return text!=null && !text.isBlank() && text.length()<=limit;
    }
    private static boolean within(String text, int limit) {
        return text==null || text.length()<=limit;
    }
    private static String period(LocalDateTime now) {
        return now.getHour()<12 ? "AM" : "PM";
    }

    List<Schedule> schedules(Actor a) {
        role(a,"REGISTRATION");
        var now=LocalDateTime.now(ZONE);
        return visits.schedules(now.toLocalDate(),period(now));
    }

    List<Patient> patients(Actor a,String q) {
        role(a,"REGISTRATION");
        check(filled(q,40));
        return visits.patients(q.trim());
    }

    Visit register(Actor a, Registration request) {
        role(a,"REGISTRATION");
        check(request.settlementId()==1 || request.settlementId()==2);
        if (visits.lockSlot(request.scheduleId())==null) throw missing();
        var now=LocalDateTime.now(ZONE);
        var schedule=visits.schedules(now.toLocalDate(),period(now)).stream()
                .filter(s -> s.id()==request.scheduleId() && s.remaining()>0).findFirst()
                .orElseThrow(() -> new ApiProblem(409,"SLOT_CLOSED","号源已满或午别已变化"));
        long patientId;
        if (request.patientId()!=null) {
            patientId=request.patientId();
            if (visits.patientId(patientId)==null) throw missing();
        } else {
            check(filled(request.patientName(),40) && filled(request.identityNo(),32)
                    && request.identityNo().matches("DEMO-[a-zA-Z0-9]{4,24}")
                    && request.phone()!=null && request.phone().matches("1[0-9]{10}")
                    && within(request.address(),80) && within(request.gender(),8)
                    && (request.birthDate()==null || !request.birthDate().isAfter(now.toLocalDate())));
            var patient=new Key();
            try {
                visits.addPatient(patient,request,"M"+UUID.randomUUID().toString().replace("-",""));
            } catch (DuplicateKeyException duplicate) {
                throw new ApiProblem(409,"DUPLICATE_PATIENT","已存在患者档案，请查询后复诊");
            }
            patientId=patient.id;
        }
        var key=new Key();
        var fee=request.booklet()? schedule.fee().add(BigDecimal.ONE) : schedule.fee();
        visits.register(key,patientId,schedule,request,now.toLocalDate(),fee);
        return visible(a,key.id);
    }

    Page page(Actor a,String query,int page,int size) {
        check(page>0 && page<=1_000_000 && size>0 && size<=100 && within(query,40));
        String q=query.trim();
        var counts=visits.stats(a,q);
        int offset=(page-1)*size;
        var rows=q.isEmpty() && a.role().equals("DOCTOR")
                ? visits.doctorPage(a.id(),size,offset) : visits.list(a,q,size,offset);
        return new Page(rows,counts.total(),counts.waiting(),counts.seen());
    }

    private Visit visible(Actor a,long id) {
        var patient=visits.visible(a,id);
        if (patient==null) throw missing();
        return patient;
    }
    private Visit locked(Actor a,long id) {
        if (visits.lockVisit(id)==null) throw missing();
        return visible(a,id);
    }
    private void activeDoctor(Actor a,long id) {
        role(a,"DOCTOR");
        require(locked(a,id).status().equals("ACTIVE"));
    }
    private boolean inScope(Actor a,Order item) {
        if ("DOCTOR".equals(a.role()) || "REGISTRATION".equals(a.role())) return true;
        return item.kind().equals(TASKS.get(a.role()))
                && ("DRUG".equals(item.kind()) || Objects.equals(item.departmentId(),a.departmentId()))
                && !Set.of("UNPAID","REFUNDED").contains(item.status());
    }

    Detail detail(Actor a,long id) {
        var visit=visible(a,id);
        boolean doctor=a.role().equals("DOCTOR");
        boolean window=a.role().equals("REGISTRATION");
        List<Order> rows=orders.orders(id,window).stream().filter(item -> inScope(a,item)).toList();
        return new Detail(visit, doctor ? visits.chart(id) : null, rows,
                doctor || window ? orders.payments(id) : List.of());
    }

    void visitAction(Actor a,long id,String command) {
        role(a,command.equals("cancel")?"REGISTRATION":"DOCTOR");
        var visit=locked(a,id);
        switch (command) {
            case "accept" -> require(visits.transition(id,"WAITING","ACTIVE")==1);
            case "cancel" -> require(visits.transition(id,"WAITING","CANCELLED")==1);
            case "finish" -> {
                require("ACTIVE".equals(visit.status()));
                var chart=visits.chart(id);
                require(chart!=null && filled(chart.diagnosis(),500));
                require(orders.orders(id,false).stream()
                        .allMatch(o -> Set.of("DISPENSED","REPORTED","REFUNDED").contains(o.status())));
                require(visits.transition(id,"ACTIVE","FINISHED")==1);
            }
            default -> throw missing();
        }
    }

    void record(Actor a,long id,Notes n) {
        activeDoctor(a,id);
        check(filled(n.chiefComplaint(),500) && within(n.presentIllness(),1000) && within(n.treatment(),500)
                && within(n.pastHistory(),500) && within(n.allergies(),500) && within(n.exam(),500)
                && within(n.initialDiagnosis(),500) && within(n.advice(),500));
        if (visits.chart(id)==null) visits.createNotes(id,n);
        else visits.updateNotes(id,n);
    }

    void diagnosis(Actor a,long id,Diagnosis d) {
        activeDoctor(a,id);
        check(filled(d.diagnosis(),500) && filled(d.plan(),500));
        var chart=visits.chart(id);
        require(chart!=null);
        visits.diagnose(chart.id(),d);
        visits.clearDisease(chart.id());
        visits.linkDisease(chart.id(),d.diagnosis());
    }

    List<Item> catalog(Actor a,String kind) {
        role(a,"DOCTOR");
        check(kind!=null && TASKS.containsValue(kind));
        return "DRUG".equals(kind) ? orders.drugs() : orders.items(kind);
    }

    void prescribe(Actor a,long id,Orders body) {
        activeDoctor(a,id);
        var record=visits.chart(id);
        require(record!=null);
        check(body.lines()!=null && !body.lines().isEmpty() && body.lines().size()<=50);
        var prices=catalog(a,body.kind());
        boolean drug="DRUG".equals(body.kind());
        if (drug) require(filled(record.diagnosis(),500));
        Set<Long> used=new HashSet<>();
        for (Line line:body.lines()) {
            check(line!=null && used.add(line.itemId()) && within(line.remark(),200));
            Item item=prices.stream().filter(i -> i.id()==line.itemId()).findFirst().orElseThrow(ClinicService::missing);
            if (drug) {
                check(line.quantity()>0 && line.quantity()<=999 && filled(line.usage(),80) && filled(line.dose(),80)
                        && filled(line.frequency(),80) && line.days()!=null && line.days()>0 && line.days()<=365
                        && within(line.purpose(),200) && within(line.bodyPart(),100));
            } else {
                check(line.quantity()==1 && filled(line.purpose(),200) && filled(line.bodyPart(),100));
            }
            var key=new Key();
            BigDecimal amount=item.price().multiply(BigDecimal.valueOf(line.quantity()));
            orders.open(key,id,record.id(),body.kind(),drug?null:item.id(),drug?item.id():null,line,amount);
            switch (body.kind()) {
                case "EXAM" -> orders.exam(key.id,item.departmentId());
                case "LAB" -> orders.lab(key.id,item.departmentId());
                case "DISPOSAL" -> orders.disposal(key.id,item.departmentId());
                case "DRUG" -> orders.prescribe(key.id,record.id(),line);
                default -> throw missing();
            }
        }
    }

    void pay(Actor a,long id,Charge bill) {
        role(a,"REGISTRATION");
        require("ACTIVE".equals(locked(a,id).status()));
        check(bill.orderIds()!=null && !bill.orderIds().isEmpty() && bill.orderIds().size()<=100
            && bill.amount()!=null && bill.amount().signum()>0 && bill.amount().scale()<=2);
        Set<Long> ids=new HashSet<>(bill.orderIds());
        check(ids.size()==bill.orderIds().size() && !ids.contains(null));
        var lines=orders.orders(id,true).stream().filter(o -> ids.contains(o.id())).toList();
        if (lines.size()!=ids.size()) throw missing();
        require(lines.stream().allMatch(o -> "UNPAID".equals(o.status())));
        var sum=lines.stream().map(Order::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(bill.amount())!=0) throw new ApiProblem(409,"AMOUNT_MISMATCH","合计与待缴金额不符");
        for (var line:lines) {
            require(orders.change(id,line.id(),"UNPAID","PAID",null,null,null)==1);
            orders.receipt(line.id(),"CHARGE",line.amount(),a.id());
        }
    }

    void orderAction(Actor a,long id,String cmd,Action form) {
        switch(cmd) {
            case "refund" -> role(a,"REGISTRATION");
            case "dispense","return" -> role(a,"PHARMACY");
            case "execute","report" -> {
                if (!Set.of("CHECK","LAB","DISPOSAL").contains(a.role())) throw new ApiProblem(403,"FORBIDDEN","仅医技岗位可操作");
            }
            default -> throw missing();
        }
        var visit=locked(a,id);
        var line=orders.orders(id,"REGISTRATION".equals(a.role())).stream()
                .filter(o -> o.id()==form.orderId() && inScope(a,o)).findFirst().orElseThrow(ClinicService::missing);
        long key=line.id();
        switch(cmd) {
            case "refund" -> {
                require(Set.of("PAID","RETURNED").contains(line.status()));
                require(orders.change(id,key,line.status(),"REFUNDED",null,null,null)==1);
                orders.receipt(key,"REFUND",line.amount().negate(),a.id());
            }
            case "execute" -> {
                require("ACTIVE".equals(visit.status()));
                require(orders.change(id,key,"PAID","EXECUTED",a.id(),null,null)==1);
            }
            case "report" -> {
                check(filled(form.result(),1000));
                require("ACTIVE".equals(visit.status()));
                require(orders.change(id,key,"EXECUTED","REPORTED",null,a.id(),form.result())==1);
            }
            case "dispense","return" -> {
                boolean dispense=cmd.equals("dispense");
                if (dispense) require("ACTIVE".equals(visit.status()));
                require(orders.change(id,key,dispense?"PAID":"DISPENSED",dispense?"DISPENSED":"RETURNED",
                                      null,null,null)==1);
                int delta=dispense ? -line.quantity() : line.quantity();
                if (orders.stock(line.itemId(),delta)!=1) throw new ApiProblem(409,"STOCK_LOW","库存不足");
                orders.movement(key,dispense?"DISPENSE":"RETURN",delta,a.id());
            }
            default -> throw missing();
        }
    }
}
