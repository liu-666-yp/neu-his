<!-- Codex 辅助实现。仅医生主动确认时把两个可编辑字段交给父表单，组件不保存病历。 -->
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { MagicStick } from '@element-plus/icons-vue'
import axios from 'axios'

type Draft = { chiefComplaint: string; presentIllness: string }
type Result = {
  visitId: number
  sampleId: string
  input: string
  source: { id: string; title: string; text: string }
  draft: Draft
}

const props = defineProps<{ visitId: number; token: string }>()
const emit = defineEmits<{ confirm: [draft: Draft] }>()
const sample = ref('cough')
const result = ref<Result>()
const busy = ref(false)
const warning = ref('')
const ready = computed(() => result.value?.draft.chiefComplaint.trim() && result.value.draft.presentIllness.trim())
let request: globalThis.AbortController | undefined

function reset() {
  request?.abort()
  request = undefined
  busy.value = false
  result.value = undefined
  warning.value = ''
}

watch([() => props.visitId, () => props.token, sample], reset, { flush: 'sync' })
onBeforeUnmount(reset)

const errors: Record<string, string> = {
  AI_TIMEOUT: '模型响应超时',
  AI_FORMAT: '草稿未通过原文核对',
  AI_EMPTY: '模型没有返回草稿',
  AI_UNAVAILABLE: '本地模型暂不可用',
  NO_REFERENCE: '没有匹配的记录依据',
}

function failure(error: unknown) {
  if (axios.isAxiosError(error)) {
    const status = error.response?.status
    if (status === 401 || status === 403) return '请核对登录状态和当前接诊权限。'
    if (status === 504 || error.code === 'ECONNABORTED') return '模型响应超时，请手工录入。'
    const message = errors[error.response?.data?.code]
    if (typeof message === 'string') return message + '，请手工录入。'
  }
  return '暂未生成有效草稿，请手工录入。'
}

async function generate() {
  if (busy.value || result.value) return
  warning.value = ''
  busy.value = true
  const controller = new globalThis.AbortController()
  request = controller
  try {
    const { data } = await axios.post<Result>('/api/v1/ai/drafts', {
      visitId: props.visitId, sampleId: sample.value,
    }, {
      timeout: 15000, signal: controller.signal,
      headers: { Authorization: 'Bearer ' + props.token },
    })
    if (controller.signal.aborted) return
    if (data?.visitId !== props.visitId || data?.sampleId !== sample.value
      || ![data.input, data.source?.id, data.source?.title, data.source?.text,
        data.draft?.chiefComplaint, data.draft?.presentIllness]
        .every((text) => typeof text === 'string' && text.trim())) {
      throw new Error('Invalid draft')
    }
    result.value = data
  } catch (error) {
    if (!controller.signal.aborted) warning.value = failure(error)
  } finally {
    if (request === controller) {
      busy.value = false
      request = undefined
    }
  }
}

function confirm() {
  if (!ready.value || !result.value || result.value.visitId !== props.visitId) return
  const { chiefComplaint, presentIllness } = result.value.draft
  emit('confirm', { chiefComplaint: chiefComplaint.trim(), presentIllness: presentIllness.trim() })
  reset()
}
</script>

<template>
  <section class="ai-draft" aria-label="AI 病历草稿">
    <div class="ai-toolbar">
      <strong><MagicStick aria-hidden="true" />AI 病历草稿</strong>
      <div class="ai-controls">
        <select v-model="sample" aria-label="模拟问诊样例" :disabled="busy || !!result">
          <option value="cough">咳嗽问诊</option>
          <option value="sprain">运动后踝痛</option>
        </select>
        <button v-if="busy" type="button" @click="reset">取消</button>
        <button v-else-if="!result" type="button" class="ai-primary" @click="generate">生成草稿</button>
      </div>
    </div>
    <p v-if="busy" role="status">正在检索记录要点并整理模拟问诊…</p>
    <p v-else-if="warning" role="alert">{{ warning }}</p>
    <p v-else-if="!result">仅用虚构样例演示，本地模型不会读取当前病历。也可直接手工录入。</p>
    <template v-if="result">
      <div class="ai-evidence">
        <p><b>模拟问诊</b>{{ result.input }}</p>
        <p><b>检索依据 · {{ result.source.id }}</b>{{ result.source.title }} · {{ result.source.text }}</p>
      </div>
      <label>主诉草稿
        <textarea v-model="result.draft.chiefComplaint" rows="1" maxlength="500" />
      </label>
      <label>现病史草稿
        <textarea v-model="result.draft.presentIllness" rows="2" maxlength="1000" />
      </label>
      <p>请核对原文。确认后仅填入表单，仍需医生手动保存病历。</p>
      <div class="ai-controls">
        <button type="button" @click="reset">放弃草稿</button>
        <button type="button" class="ai-primary" :disabled="!ready" @click="confirm">确认填入表单</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.ai-draft {
  min-width: 0; padding: 14px 16px; margin-bottom: 14px;
  display: grid; gap: 10px; color: #163d3d; background: #eef8f5;
  border: 1px solid #d9e7e4; border-radius: 12px; font-size: 14px;
}
.ai-toolbar, .ai-controls, strong {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px;
}
.ai-toolbar { justify-content: space-between; }
.ai-controls { justify-content: flex-end; }
strong { color: #08695e; font-size: 15px; }
svg { width: 18px; height: 18px; }
p { margin: 0; line-height: 1.6; font-size: 13px; color: #496b66; }
[role="alert"] { color: #973b24; }
.ai-evidence { padding: 10px 12px; background: white; border-radius: 8px; }
.ai-evidence p + p { margin-top: 6px; }
b { margin-right: 10px; color: #164d48; }
label { display: grid; gap: 5px; font-weight: 500; }
button, select, textarea {
  min-width: 0; min-height: 34px; padding: 7px 11px; line-height: 1.5;
  background: white; border: 1px solid #bcdbd4; border-radius: 7px;
  color: #163d3d; font: inherit; font-size: 13px;
}
textarea { resize: vertical; width: 100%; font-weight: normal; }
button.ai-primary { color: white; background: #08776c; border-color: #08776c; }
button:not(:disabled):hover { border-color: #04584f; }
button.ai-primary:not(:disabled):hover { background: #04584f; }
button:disabled { cursor: not-allowed; opacity: .55; }
</style>
