// Codex 辅助实现。使用自编模拟问诊和记录要点检索，候选内容不写入病历。
package org.openhis.ai;

import org.openhis.common.security.Actor;
import org.openhis.common.security.ApiProblem;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
class DraftService {
    record Source(String id, String title, String text) {}
    record Draft(String chiefComplaint, String presentIllness) {}
    record Result(long visitId, String sampleId, String input, Source source, Draft draft) {}

    private record Entry(Source source, List<String> terms) {
        long score(String input) {
            return terms.stream().filter(input::contains).count();
        }
    }

    private static final Map<String, List<String>> SAMPLES = Map.of(
            "cough", List.of("咳嗽3天", "夜间咳嗽明显，偶有少量白痰"),
            "sprain", List.of("昨日运动后出现右踝肿胀，行走时疼痛加重", "右踝疼痛1天"));

    private static final List<Entry> KNOWLEDGE = List.of(
            new Entry(new Source("H01", "咳嗽问诊记录", "主诉记录咳嗽时长。现病史保留发作时段与咳痰情况。"),
                    List.of("咳嗽", "夜间", "痰")),
            new Entry(new Source("H02", "踝部问诊记录", "主诉记录踝痛部位和时长。现病史保留运动经过、肿胀及行走感受。"),
                    List.of("踝", "运动", "行走", "疼痛")),
            new Entry(new Source("H03", "头痛问诊记录", "主诉记录头痛时长。现病史保留部位和发作频次。"),
                    List.of("头痛", "头部", "发作")));

    private final DraftMapper visits;
    private final LocalDraftModel model;

    DraftService(DraftMapper visits, LocalDraftModel model) {
        this.visits = visits;
        this.model = model;
    }

    Result generate(Actor actor, long visitId, String sampleId) {
        requireActiveDoctor(actor, visitId);
        List<String> sentences = SAMPLES.get(sampleId);
        if (sentences == null) throw new ApiProblem(400, "BAD_INPUT", "请选择已提供的教学样例");
        String input = String.join("。", sentences) + "。";
        Source source = retrieve(input);
        Draft draft = model.extract(sentences, source);
        // 推理期间就诊可能结束，返回前再次检查归属与状态。
        requireActiveDoctor(actor, visitId);
        return new Result(visitId, sampleId, input, source, draft);
    }

    private void requireActiveDoctor(Actor actor, long visitId) {
        if (actor == null || !"DOCTOR".equals(actor.role()) || visits.activeVisit(visitId, actor.id()) != 1) {
            throw new ApiProblem(403, "VISIT_DENIED", "仅接诊医生能为本次就诊生成草稿");
        }
    }

    static Source retrieve(String input) {
        Source best = null;
        long max = 0;
        for (Entry entry : KNOWLEDGE) {
            long score = entry.score(input);
            if (score > max) {
                max = score;
                best = entry.source();
            }
        }
        if (best == null) throw new ApiProblem(422, "NO_REFERENCE", "没有匹配的记录依据，请手工录入");
        return best;
    }
}
