// Codex 辅助实现。病历与收费只能在各自的业务服务校验挂号归属后查询。
package org.openhis.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class IdentityController {
    private final IdentityService service;

    IdentityController(IdentityService service) {
        this.service = service;
    }

    record Credentials(String username, String password) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }

    @PostMapping("/auth/login")
    IdentityService.Login login(@RequestBody Credentials credentials, HttpServletRequest request) {
        return service.login(credentials.username(), credentials.password(), request.getRemoteAddr());
    }

    @GetMapping("/auth/me")
    Actor me(@AuthenticationPrincipal Actor actor) {
        return actor;
    }

    @GetMapping("/patients/{id}")
    IdentityService.PatientView patient(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
        return service.patient(actor, id);
    }
}
