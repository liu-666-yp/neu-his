// Codex 辅助实现。路径以本次挂号为中心，身份仅取自认证上下文。
package org.openhis.clinic;

import org.openhis.common.security.Actor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static org.openhis.clinic.ClinicData.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/clinic")
class ClinicController {
    private final ClinicService service;
    private static final Map<String,Boolean> OK=Map.of("ok",true);

    ClinicController(ClinicService service) {
        this.service=service;
    }

    @GetMapping("/schedules")
    List<Schedule> schedules(@AuthenticationPrincipal Actor actor) {
        return service.schedules(actor);
    }

    @GetMapping("/patients")
    List<Patient> patients(@AuthenticationPrincipal Actor actor,@RequestParam String q) {
        return service.patients(actor,q);
    }

    @PostMapping("/visits")
    Visit register(@AuthenticationPrincipal Actor actor,@RequestBody Registration form) {
        return service.register(actor,form);
    }

    @GetMapping("/visits")
    Page list(@AuthenticationPrincipal Actor actor,@RequestParam(defaultValue="") String q,
              @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size) {
        return service.page(actor,q,page,size);
    }

    @GetMapping("/visits/{id}")
    Detail visit(@AuthenticationPrincipal Actor actor,@PathVariable long id) {
        return service.detail(actor,id);
    }

    @PostMapping("/visits/{id}/{cmd:accept|cancel|finish}")
    Map<String,Boolean> visitAction(@AuthenticationPrincipal Actor actor,@PathVariable long id,@PathVariable String cmd) {
        service.visitAction(actor,id,cmd);
        return OK;
    }

    @PostMapping("/visits/{id}/record")
    Map<String,Boolean> record(@AuthenticationPrincipal Actor actor,@PathVariable long id,@RequestBody Notes form) {
        service.record(actor,id,form);
        return OK;
    }

    @PostMapping("/visits/{id}/diagnosis")
    Map<String,Boolean> diagnosis(@AuthenticationPrincipal Actor actor,@PathVariable long id,@RequestBody Diagnosis form) {
        service.diagnosis(actor,id,form);
        return OK;
    }

    @GetMapping("/catalog")
    List<Item> catalog(@AuthenticationPrincipal Actor actor,@RequestParam String kind) {
        return service.catalog(actor,kind);
    }

    @PostMapping("/visits/{id}/orders")
    Map<String,Boolean> prescribe(@AuthenticationPrincipal Actor actor,@PathVariable long id,@RequestBody Orders form) {
        service.prescribe(actor,id,form);
        return OK;
    }

    @PostMapping("/visits/{id}/pay")
    Map<String,Boolean> pay(@AuthenticationPrincipal Actor actor,@PathVariable long id,@RequestBody Charge form) {
        service.pay(actor,id,form);
        return OK;
    }

    @PostMapping("/visits/{id}/{cmd:execute|report|dispense|refund|return}")
    Map<String,Boolean> orderAction(@AuthenticationPrincipal Actor actor,@PathVariable long id,
                                  @PathVariable String cmd,@RequestBody Action form) {
        service.orderAction(actor,id,cmd,form);
        return OK;
    }
}
