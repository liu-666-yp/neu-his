<!-- AI 辅助实现（基于 Codex 初稿完善）D3 的科室选择入口。推荐与可选项均来自同一次导诊，仅展示服务端返回的有效科室。 -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowRight, Clock, OfficeBuilding, WarningFilled } from '@element-plus/icons-vue'
import type { Department, State } from '../../api/triage'

const props = defineProps<{ state: State; locked: boolean }>()
const emit = defineEmits<{ choose: [id: number] }>()

// 教学专长范围来自 docs/schedule.md，仅用于说明科室范围，不作疾病判断。
const scopes: Record<string, string[]> = {
  内科: ['呼吸与咳嗽', '消化与腹痛', '心血管与血压'],
  外科: ['普外与腹部不适', '外伤与伤口', '外伤与扭伤'],
  皮肤科: ['湿疹与瘙痒', '皮疹与痤疮', '皮肤过敏'],
  耳鼻喉科: ['鼻炎与鼻塞', '咽喉与声音', '耳鸣与听力'],
  眼科: ['眼睛痒与干眼', '视力与屈光', '眼底与视觉'],
  口腔科: ['牙体与牙痛', '牙周与牙龈', '口腔黏膜'],
}

function scopeOf(name: string) {
  return scopes[name] ?? []
}

const departments = computed<Department[]>(() =>
  props.state.departments.filter(dept => Number.isSafeInteger(dept.id) && dept.id > 0 && !!dept.name),
)
const validIds = computed(() => new Set(departments.value.map(dept => dept.id)))
const recommended = computed<Department | null>(() => {
  const candidate = props.state.recommended
  if (!candidate || !validIds.value.has(candidate.id)) return null
  return departments.value.find(dept => dept.id === candidate.id) ?? null
})
const invalidRecommendation = computed(() => !!props.state.recommended && !recommended.value)
// 只认可仍在本轮有效科室目录中的上次选择，避免展示过期或停用的科室。
const lastChoice = computed<Department | null>(() => {
  const chosen = props.state.department
  if (!chosen || !validIds.value.has(chosen.id)) return null
  return departments.value.find(dept => dept.id === chosen.id) ?? null
})
const alternatives = computed(() =>
  departments.value.filter(dept => dept.id !== recommended.value?.id),
)

const submitting = ref(false)
const busy = computed(() => props.locked || submitting.value)
const disabled = busy

watch(() => props.locked, locked => {
  if (!locked) submitting.value = false
})
watch(() => props.state.revision, () => {
  submitting.value = false
})
watch(() => props.state.department?.id, () => {
  submitting.value = false
})

// 部分测试替身或失败响应会在同一轮事件循环内结束，补一次异步检查避免本地点击锁滞留。
function releaseIfUnlocked() {
  globalThis.setTimeout(() => {
    if (!props.locked) submitting.value = false
  }, 0)
}

function choose(id: number) {
  if (disabled.value || !validIds.value.has(id)) return
  submitting.value = true
  emit('choose', id)
  releaseIfUnlocked()
}

const statusBadge = computed(() => {
  if (busy.value) return { label: '处理中', kind: 'submitting' as const }
  if (!departments.value.length) return { label: '暂无可选科室', kind: 'sync' as const }
  if (invalidRecommendation.value) return { label: '推荐已失效', kind: 'sync' as const }
  if (!recommended.value) return { label: '待自行选择', kind: 'pending' as const }
  if (lastChoice.value) return { label: '重新选科', kind: 'sync' as const }
  return { label: '待选择', kind: 'pending' as const }
})
</script>
<template>
  <section class="selection department-choice">
    <div class="department-head">
      <div>
        <p class="eyebrow"><OfficeBuilding /> 第 2 步 · 选择科室</p>
        <h1>选择就诊科室</h1>
      </div>
      <span :class="['status-pill', `is-${statusBadge.kind}`]" role="status">{{ statusBadge.label }}</span>
    </div>
    <p class="lead">请参考本次问询摘要与各科室教学专长范围，采纳 AI 推荐或自行改选有效科室。</p>

    <div class="summary-card" aria-label="本次问询摘要">
      <span class="summary-title">本次问询摘要（服务端受控摘要）</span>
      <dl class="summary-list">
        <div><dt>主诉</dt><dd>{{ state.symptom || '待补充' }}</dd></div>
        <div><dt>持续时长</dt><dd>{{ state.duration || '待补充' }}</dd></div>
        <div><dt>伴随情况</dt><dd>{{ state.extra || '待补充' }}</dd></div>
      </dl>
      <p class="summary-note">「AI 推荐」仅作导诊参考，最终以您实际选择的科室为准。教学专长范围依据排班说明整理，不构成诊断。</p>
    </div>

    <div v-if="busy" class="status-banner is-submitting" role="status" aria-live="polite">
      <Clock />
      <div>
        <strong>正在处理科室选择</strong>
        <p>正在向服务端提交本次科室选择，或等待最新状态核验；请稍候，请勿重复点击，切换完成前不会提交挂号。</p>
      </div>
    </div>
    <div v-else-if="!departments.length" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>暂无可选科室</strong>
        <p>本次会话没有返回有效科室，请稍后重试或使用上方“重新导诊”开始新的会话。</p>
      </div>
    </div>
    <div v-else-if="invalidRecommendation" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>AI 推荐已失效</strong>
        <p>原推荐科室已不在本次有效科室目录中，已忽略该推荐。请从下方有效科室中重新选择。</p>
      </div>
    </div>
    <div v-else-if="!recommended" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>本次暂无 AI 推荐</strong>
        <p>没有可展示的推荐科室，请从下方有效科室中自行选择；选择任一有效科室即可继续查看出诊医生。</p>
      </div>
    </div>
    <div v-else-if="lastChoice" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>返回重选，已保留上次选择提示</strong>
        <p>上次实际选择为「{{ lastChoice.name }}」。重新选择科室后会清除旧医生选择与确认信息，且不会自动提交挂号。</p>
      </div>
    </div>

    <div v-if="recommended" class="recommended" :class="{ 'is-selected': lastChoice?.id === recommended.id }">
      <div class="row">
        <div>
          <p class="eyebrow"><OfficeBuilding /> AI 推荐科室</p>
          <h2>{{ recommended.name }}</h2>
          <div class="tags">
            <span class="tag is-recommended">AI 推荐</span>
            <span v-if="lastChoice?.id === recommended.id" class="tag is-selected">上次选择</span>
          </div>
        </div>
        <button type="button" class="primary" :disabled="disabled" @click="choose(recommended.id)">查看出诊医生 <ArrowRight /></button>
      </div>
      <p v-if="state.phase === 'RECOMMENDED' && state.question" class="recommendation-note"><strong>AI 推荐说明：</strong>{{ state.question }}</p>
      <div class="scope">
        <span class="scope-label">教学专长范围</span>
        <ul v-if="scopeOf(recommended.name).length" class="scope-list">
          <li v-for="item in scopeOf(recommended.name)" :key="item">{{ item }}</li>
        </ul>
        <p v-else class="scope-fallback">具体范围以出诊医生专长与可预约号源为准。</p>
      </div>
      <p class="scope-note">以上范围依据教学排班说明整理，仅作导诊参考，不构成诊断。</p>
    </div>

    <h3>{{ recommended ? '其他有效科室' : '有效科室' }} <small v-if="alternatives.length">共 {{ alternatives.length }} 个可选</small></h3>
    <div v-if="alternatives.length" class="dept-grid">
      <article v-for="dept in alternatives" :key="dept.id" class="dept-card" :class="{ 'is-selected': lastChoice?.id === dept.id }">
        <div class="dept-head">
          <div>
            <h4>{{ dept.name }}</h4>
            <div class="tags">
              <span v-if="lastChoice?.id === dept.id" class="tag is-selected">上次选择</span>
              <span class="tag is-available">有效科室</span>
            </div>
          </div>
          <button type="button" class="secondary" :disabled="disabled"
            :aria-label="`选择${dept.name}并查看出诊医生`" @click="choose(dept.id)">{{ dept.name }}<ArrowRight /></button>
        </div>
        <div class="scope">
          <span class="scope-label">教学专长范围</span>
          <ul v-if="scopeOf(dept.name).length" class="scope-list">
            <li v-for="item in scopeOf(dept.name)" :key="item">{{ item }}</li>
          </ul>
          <p v-else class="scope-fallback">具体范围以出诊医生专长与可预约号源为准。</p>
        </div>
      </article>
    </div>
    <p v-else-if="departments.length" class="empty-note">没有其他可改选的有效科室。</p>
  </section>
</template>
<style scoped>
.department-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.department-head .eyebrow {
  margin-bottom: 4px;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  min-height: 28px;
  padding: 0 12px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}
.status-pill.is-pending {
  color: #2c4a76;
  background: #eaf1ff;
}
.status-pill.is-submitting {
  color: var(--blue);
  background: #dceaff;
}
.status-pill.is-sync {
  color: #973715;
  background: #fff1e8;
}
.status-banner {
  margin-top: 18px;
  padding: 14px 16px;
  border-radius: 14px;
  display: flex;
  align-items: flex-start;
  gap: 10px;
  font-size: 14px;
  line-height: 1.6;
}
.status-banner svg {
  margin-top: 3px;
}
.status-banner strong {
  display: block;
  font-size: 15px;
}
.status-banner p {
  margin-top: 4px;
  font-size: 14px;
  color: inherit;
}
.status-banner.is-submitting {
  color: #1c4ba8;
  background: #edf4ff;
  border: 1px solid #c7ddff;
}
.status-banner.is-sync {
  color: #973715;
  background: #fff3eb;
  border: 1px solid #f7cfb8;
}
.summary-card {
  margin-top: 20px;
  padding: 14px 16px;
  border-radius: 14px;
  background: #f7faff;
  border: 1px solid var(--line);
}
.summary-title {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: #294669;
  margin-bottom: 8px;
}
.summary-list {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px 14px;
}
.summary-list div {
  min-width: 0;
}
.summary-list dt {
  font-size: 12px;
  color: var(--muted);
}
.summary-list dd {
  margin-top: 2px;
  font-size: 14px;
  font-weight: 550;
  overflow-wrap: anywhere;
}
.summary-note {
  margin-top: 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--muted);
}
.recommended.is-selected,
.dept-card.is-selected {
  border-color: #8fd6c9;
  box-shadow: 0 0 0 2px #d6f6ef;
}
.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 6px;
}
.tag {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.tag.is-recommended {
  color: var(--blue);
  background: #eaf1ff;
}
.tag.is-selected {
  color: #057569;
  background: #d6f6ef;
}
.tag.is-available {
  color: #536988;
  background: #eef2f8;
}
.recommendation-note {
  margin-top: 12px;
  padding: 8px 12px;
  border-radius: 8px;
  border-left: 3px solid #9ac2ff;
  background: #f7faff;
  font-size: 14px;
  color: #24416a;
}
.scope {
  margin-top: 12px;
}
.recommended .scope {
  margin-top: 14px;
}
.scope-label {
  display: block;
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 600;
  color: #294669;
}
.scope-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.scope-list li {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 13px;
  color: #294669;
  background: #f1f6ff;
  border: 1px solid #dbe7fa;
}
.scope-fallback {
  font-size: 13px;
}
.scope-note {
  margin-top: 10px;
  font-size: 12px;
  line-height: 1.6;
}
.dept-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
.dept-card {
  display: flex;
  flex-direction: column;
  padding: 18px;
  border-radius: 16px;
  background: #fff;
  border: 1px solid var(--line);
  box-shadow: 0 3px 10px #3e689806;
}
.dept-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.dept-head h4 {
  margin: 0;
  font-size: 17px;
  font-weight: 650;
  color: #172b4e;
}
.dept-card .secondary {
  min-height: 40px;
  padding: 0 14px;
  font-size: 14px;
  border-radius: 10px;
}
.dept-card .scope {
  flex: 1;
}
.empty-note {
  margin-top: 18px;
  text-align: center;
}
@media (max-width: 640px) {
  .summary-card {
    padding: 12px;
  }
  .summary-list {
    grid-template-columns: 1fr;
    gap: 6px;
  }
  .dept-grid {
    grid-template-columns: 1fr;
  }
  .dept-card {
    padding: 14px;
  }
  .recommended .primary {
    width: 100%;
  }
  .status-banner {
    padding: 12px 14px;
    font-size: 13px;
  }
  .status-banner p {
    font-size: 13px;
  }
}
</style>
