// Codex 辅助实现。只接收挂号 ID 和教学样例代号，不接收病例文本。
package org.openhis.ai;

import com.fasterxml.jackson.databind.JsonNode;
import org.openhis.common.security.Actor;
import org.openhis.common.security.ApiProblem;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DraftController {
    private final DraftService service;

    DraftController(DraftService service) {
        this.service = service;
    }

    @PostMapping("/api/v1/ai/drafts")
    DraftService.Result generate(@AuthenticationPrincipal Actor actor, @RequestBody JsonNode request) {
        var id = request.path("visitId");
        var sample = request.path("sampleId");
        if (request.size() != 2 || !id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() < 1
                || !sample.isTextual()) {
            throw new ApiProblem(400, "BAD_INPUT", "请指定挂号和教学样例");
        }
        return service.generate(actor, id.longValue(), sample.textValue());
    }
}
