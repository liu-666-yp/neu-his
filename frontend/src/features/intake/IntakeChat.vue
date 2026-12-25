<!-- AI 编程助手（DeepSeek Harness）基于仓库 Codex 初稿完善 D2 的问询入口。摘要只读服务端字段，对话只回显服务端返回的安全摘要。 -->
<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { Top, Refresh } from '@element-plus/icons-vue'
import type { State } from '../../api/triage'

const props = defineProps<{ state: State; locked: boolean; thinking: boolean }>()
const emit = defineEmits<{ send: [text: string] }>()

type Field = 'symptom' | 'duration' | 'extra'
const fields: Field[] = ['symptom', 'duration', 'extra']
const labels: Record<Field, string> = { symptom: '主诉', duration: '时长', extra: '伴随情况' }
const text = ref('')
const page = ref(0)
const warning = ref('')
const retry = ref(false)
const retryText = ref('')
const sending = ref(false)
const liveQuestion = ref('')
const input = ref<globalThis.HTMLTextAreaElement>()
const root = ref<globalThis.HTMLElement>()
const choices = [
  [['咳嗽', '喉咙痛', '眼睛痒'], ['皮疹', '牙疼', '扭伤']],
  [['今天', '3天', '1周'], ['2小时', '2天', '1个月']],
  [['没有', '发热', '头痛'], ['鼻塞', '咽痛', '腹痛']],
]
const placeholders = ['请描述模拟症状，例如“咳嗽”', '输入持续时间，例如“3天”', '输入伴随情况，没有可填“没有”']
const history = ref<{ question: string; summary: string }[]>([])
let attempt: { revision: number; text: string } | undefined
let liveToken = 0

const missing = computed(() => fields.filter(field => !props.state[field].trim()))
const answered = computed(() => fields.length - missing.value.length)
const hasInfo = computed(() => answered.value > 0)
// 快捷回复与占位提示只看服务端已经采集的字段，不使用对话轮数推算进度。
const stage = computed(() => missing.value.length ? fields.indexOf(missing.value[0]) : -1)
const placeholder = computed(() => stage.value < 0 ? '三项信息已齐全，可继续补充模拟描述' : placeholders[stage.value])
const prompts = computed(() => stage.value < 0 ? [] : choices[stage.value][page.value] ?? [])
const busy = computed(() => props.locked || props.thinking || sending.value)
const summary = computed(() => fields.map(field => {
  const value = props.state[field].trim()
  return { field, label: labels[field], value, pending: !value }
}))
const missingHint = computed(() => missing.value.length
  ? '还需补充：' + missing.value.map(field => labels[field]).join('、')
  : '主诉、时长和伴随情况均已采集。')

function announce(question: string) {
  if (!question) return
  const token = ++liveToken
  liveQuestion.value = ''
  void nextTick(() => {
    if (token === liveToken) liveQuestion.value = '云诊助手：' + question
  })
}

function canRestoreFocus() {
  const active = globalThis.document?.activeElement
  return !active || active === globalThis.document?.body || !active.isConnected || !!root.value?.contains(active)
}

async function restoreFocus() {
  await nextTick()
  if (busy.value || !input.value || input.value.disabled || !canRestoreFocus()) return
  input.value.focus({ preventScroll: true })
  input.value.scrollIntoView?.({ block: 'nearest' })
}

watch(() => props.state, async (current, previous) => {
  const cleared = !!previous && !!(previous.symptom || previous.duration || previous.extra)
    && !current.symptom && !current.duration && !current.extra
  const newSession = !!previous && (current.revision === 0 || current.revision < previous.revision || cleared)
  if (newSession) {
    history.value = []
  } else if (previous) {
    // 一次回答可同时包含症状、时长和伴随情况，只按本轮服务端新增字段回顾。
    const updates = fields.filter(field => current[field].trim() && current[field].trim() !== previous[field].trim())
    if (updates.length) {
      const summaryText = updates
        .map(field => field === 'extra' ? '伴随情况：' + current[field].trim() : current[field].trim())
        .join(' · ')
      history.value.push({ question: previous.question, summary: summaryText })
    }
  }
  attempt = undefined
  sending.value = false
  retry.value = false
  retryText.value = ''
  text.value = warning.value = ''
  page.value = 0
  if (previous) {
    announce(current.question)
    await restoreFocus()
  }
}, { immediate: true })

watch(() => props.locked || props.thinking, async (now, before) => {
  if (now || !before) return
  sending.value = false
  const finished = attempt
  attempt = undefined
  if (finished && finished.revision === props.state.revision) {
    // 请求没有推进 revision：保留回答，允许用原 revision 重试，不自动重复发送。
    if (!text.value) text.value = finished.text
    // 重试必须重发上一次失败的快捷回复/回答，不能误用输入框中后来写下的草稿。
    retryText.value = finished.text
    retry.value = true
  }
  await restoreFocus()
})

onMounted(() => announce(props.state.question))

function handleInput() {
  warning.value = ''
  retry.value = false
  retryText.value = ''
}

function retrySend() {
  if (retryText.value) submit(retryText.value)
}

function submit(value: string) {
  if (busy.value) return
  const answer = value.trim()
  if (!answer) {
    warning.value = '请先输入模拟症状，或选择下方快捷回复。'
    return
  }
  if (answer.length > 200) {
    warning.value = '请将模拟回答控制在 200 字以内。'
    return
  }
  if (/@|(?:\d[\s-]*){7}|身份证|手机号|我叫|姓名|住址|电话/.test(answer.normalize('NFKC'))) {
    warning.value = '请移除联系方式和身份信息，只描述模拟症状。'
    return
  }
  warning.value = ''
  retry.value = false
  retryText.value = ''
  sending.value = true
  attempt = { revision: props.state.revision, text: answer }
  emit('send', answer)
  // 若上级没有接管本次发送（例如被禁用或监听方忽略），下一帧恢复可发送状态。
  void nextTick(() => {
    if (sending.value && !props.locked && !props.thinking) {
      sending.value = false
      attempt = undefined
    }
  })
}

function handleKey(event: globalThis.KeyboardEvent) {
  if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return
  event.preventDefault()
  submit(text.value)
}
</script>

<template>
  <section ref="root" class="intake" :class="{ conversation: hasInfo }">
    <p class="sr-only" role="status" aria-live="polite" aria-atomic="true">{{ liveQuestion }}</p>
    <template v-if="!hasInfo">
      <img class="mascot" src="/assistant.svg" alt="" />
      <h1>您好，我是<span>云诊助手</span></h1>
      <p class="lead">{{ state.question }}</p>
    </template>
    <template v-else>
      <h1>症状问询 <small>已填 {{ answered }} / 3 项</small></h1>
      <section class="intake-summary" aria-labelledby="intake-summary-title">
        <div class="summary-head">
          <h2 id="intake-summary-title">已采集信息</h2>
          <span class="summary-count" :class="{ done: !missing.length }">
            {{ missing.length ? '待补 ' + missing.length + ' 项' : '三项齐全' }}
          </span>
        </div>
        <dl class="summary-list">
          <div v-for="item in summary" :key="item.field" class="summary-item" :class="{ pending: item.pending }" :data-field="item.field">
            <dt>{{ item.label }}</dt>
            <dd v-if="!item.pending">{{ item.value }}</dd>
            <dd v-else>待补</dd>
          </div>
        </dl>
        <p class="summary-hint">{{ missingHint }}</p>
      </section>
      <div class="history" role="log" aria-label="本次对话" aria-live="off">
        <template v-for="(turn, index) in history" :key="index">
          <div v-if="turn.question" class="assistant">
            <img src="/assistant.svg" alt="云诊助手" /><p>{{ turn.question }}</p>
          </div>
          <p class="answer">{{ turn.summary }}</p>
        </template>
        <div class="assistant">
          <img src="/assistant.svg" alt="云诊助手" /><p>{{ state.question }}</p>
        </div>
      </div>
    </template>
    <form class="composer" @submit.prevent="submit(text)">
      <textarea ref="input" v-model="text" maxlength="200" :placeholder="placeholder" :disabled="busy"
        aria-label="输入模拟问询回答" autocomplete="off" spellcheck="false" @keydown="handleKey" @input="handleInput" />
      <div class="row">
        <span v-if="thinking" class="loading" role="status">AI 正在整理您的描述<i /></span>
        <span v-else>{{ text.length }} / 200 <span class="key-hint">· 回车发送，Shift + 回车换行</span></span>
        <button class="send" type="submit" :disabled="busy || !text.trim()" :aria-label="thinking ? '正在发送回答' : '发送回答'"><Top /></button>
      </div>
    </form>
    <p v-if="warning" class="error" role="alert">{{ warning }}</p>
    <div v-if="retry" class="retry-hint">
      <span>发送未完成，回答已保留。</span>
      <button type="button" class="link" :disabled="busy" @click="retrySend">重试发送</button>
    </div>
    <div v-if="stage >= 0" class="shortcuts">
      <div class="row">
        <span>{{ hasInfo ? '快捷回复' : '试试这些模拟症状' }}</span>
        <button type="button" :disabled="busy" class="link" @click="page = 1 - page"><Refresh />换一组</button>
      </div>
      <div class="examples">
        <button v-for="option in prompts" :key="option" type="button" :disabled="busy" @click="submit(option)">
          {{ option }}<svg viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M5 15L15 5M5 5H15V15" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" stroke-linecap="round"/></svg>
        </button>
      </div>
    </div>
    <p v-else class="complete-note">主诉、时长和伴随情况已齐全，请按 AI 追问继续或等待科室推荐。</p>
  </section>
</template>

<style scoped>
.sr-only {
  position: absolute; width: 1px; height: 1px; margin: -1px; padding: 0; overflow: hidden;
  clip: rect(0 0 0 0); white-space: nowrap; border: 0;
}
.intake-summary {
  margin-top: 16px; padding: 16px 18px; text-align: left; border: 1px solid #d7e6fa;
  border-radius: 18px; background: #ffffffd9; box-shadow: var(--shadow);
}
.summary-head { display: flex; align-items: center; justify-content: space-between; gap: 12px }
.summary-head h2 { font-size: 15px; line-height: 1.5; color: #24416a }
.summary-count {
  padding: 2px 10px; border-radius: 999px; font-size: 12px; line-height: 1.6;
  color: #9c5a18; background: #fff3e2; white-space: nowrap;
}
.summary-count.done { color: #0b756a; background: #e3f8f3 }
.summary-list { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; margin-top: 12px }
.summary-item {
  min-width: 0; padding: 10px 12px; border: 1px solid #e1ebf8;
  border-radius: 12px; background: #f8fbff;
}
.summary-item dt { color: var(--muted); font-size: 12px; line-height: 1.5 }
.summary-item dd {
  margin-top: 2px; color: #1d385c; font-size: 15px; font-weight: 600;
  line-height: 1.55; overflow-wrap: anywhere;
}
.summary-item.pending { border-style: dashed; border-color: #e5be93; background: #fffaf3 }
.summary-item.pending dd { color: #a45f20; font-weight: 550 }
.summary-hint { margin-top: 10px; font-size: 13px; line-height: 1.6; color: #5a7191 }
.retry-hint {
  display: flex; align-items: center; justify-content: center; flex-wrap: wrap; gap: 4px 10px;
  margin-top: 12px; color: #6d4a24; font-size: 14px;
}
.retry-hint .link { color: var(--blue); font-weight: 600 }
.complete-note { margin-top: 16px; font-size: 14px }
@media (max-width: 520px) {
  .intake-summary { padding: 13px 14px; border-radius: 16px }
  .summary-list { grid-template-columns: 1fr; gap: 6px }
  .summary-item { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; padding: 8px 11px }
  .summary-item dd { margin-top: 0; font-size: 14px; text-align: right }
}
</style>
