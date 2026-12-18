// Codex 辅助实现。以模拟 HTTP 响应检查草稿边界、编辑确认、放弃和切换挂号。
import { createApp, h, nextTick, reactive, type App } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import axios from 'axios'
import AiDraft from '../src/features/ai/AiDraft.vue'

vi.mock('axios', () => ({
  default: {
    post: vi.fn(),
    isAxiosError: (value: { isAxiosError?: boolean }) => value?.isAxiosError === true,
  },
}))

const http = vi.mocked(axios.post)
const confirmed = vi.fn()
const props = reactive({ token: 'synthetic-session', visitId: 1 })
const flush = () => new Promise<void>((resolve) => setImmediate(resolve))
const sample = () => ({
  visitId: 1,
  sampleId: 'cough',
  input: '咳嗽3天。夜间咳嗽明显，偶有少量白痰。',
  source: { id: 'H01', title: '咳嗽问诊记录', text: '主诉记录咳嗽时长。' },
  draft: { chiefComplaint: '咳嗽3天', presentIllness: '夜间咳嗽明显，偶有少量白痰' },
})
let app: App
let root: HTMLDivElement

function click(text: string) {
  const button = Array.from(root.querySelectorAll('button')).find((e) => e.textContent === text)
  if (!button) throw new Error('按钮不存在 ' + text)
  button.click()
}

beforeEach(() => {
  props.visitId = 1
  props.token = 'synthetic-session'
  app = createApp({ render: () => h(AiDraft, { ...props, onConfirm: confirmed }) })
  root = document.createElement('div')
  app.mount(root)
})

afterEach(() => {
  app.unmount()
  http.mockReset()
  confirmed.mockReset()
})

it('展示来源与模拟输入，仅确认后返回编辑后的两个字段，组件不发送保存请求', async () => {
  http.mockResolvedValueOnce({ data: sample() })
  click('生成草稿')
  await flush()
  expect(http).toHaveBeenCalledWith('/api/v1/ai/drafts', { visitId: 1, sampleId: 'cough' },
    expect.objectContaining({ headers: { Authorization: 'Bearer ' + props.token }, timeout: 15000 }))
  expect(root.textContent).toContain('H01')
  expect(root.textContent).toContain(sample().input)
  expect(root.textContent).toContain(sample().source.text)
  const subject = root.querySelector('textarea')!
  subject.value = '   '
  subject.dispatchEvent(new Event('input'))
  await nextTick()
  click('确认填入表单')
  expect(confirmed).not.toHaveBeenCalled()
  subject.value = '反复咳嗽三天'
  subject.dispatchEvent(new Event('input'))
  await nextTick()
  click('确认填入表单')
  await nextTick()
  expect(confirmed).toHaveBeenCalledExactlyOnceWith({ ...sample().draft, chiefComplaint: '反复咳嗽三天' })
  expect(root.querySelector('textarea')).toBeNull()
  expect(http).toHaveBeenCalledTimes(1)
})

it('放弃、切换挂号或切换登录后丢弃旧草稿', async () => {
  for (const clear of [
    () => click('放弃草稿'),
    () => { props.token = 'another-session' },
    () => { props.visitId = 2 },
  ]) {
    http.mockResolvedValueOnce({ data: sample() })
    click('生成草稿')
    await flush()
    expect(root.querySelector('textarea')).not.toBeNull()
    clear()
    await nextTick()
    expect(root.querySelector('textarea')).toBeNull()
    expect(root.textContent).not.toContain('H01')
    expect(confirmed).not.toHaveBeenCalled()
  }
})

it('切换挂号会取消请求，晚到的结果不可填入新挂号', async () => {
  let finish!: () => void
  http.mockImplementationOnce(() => new Promise((resolve) => {
    finish = () => resolve({ data: sample() })
  }))
  click('生成草稿')
  props.visitId = 2
  await nextTick()
  expect(http.mock.calls[0][2]?.signal?.aborted).toBe(true)
  finish()
  await flush()
  expect(root.querySelector('textarea')).toBeNull()
  expect(confirmed).not.toHaveBeenCalled()
})

it.each(['AI_TIMEOUT', 'AI_EMPTY', 'AI_FORMAT', 'AI_UNAVAILABLE'])('模型失败 %s 时可手工录入或重试', async (code) => {
  http.mockRejectedValueOnce({ isAxiosError: true, response: { data: { code, message: 'internal details' } } })
  click('生成草稿')
  await flush()
  expect(root.querySelector('[role="alert"]')?.textContent).toContain('手工录入')
  expect(root.textContent).not.toContain('internal details')
  expect(confirmed).not.toHaveBeenCalled()
  http.mockResolvedValueOnce({ data: sample() })
  click('生成草稿')
  await flush()
  expect(root.querySelector('textarea')).not.toBeNull()
})

it.each([null, { ...sample(), visitId: 2 }, { ...sample(), draft: {} }])('拒绝缺失或不匹配的返回值', async (data) => {
  http.mockResolvedValueOnce({ data })
  click('生成草稿')
  await flush()
  expect(root.querySelector('[role="alert"]')?.textContent).toContain('手工录入')
  expect(root.querySelector('textarea')).toBeNull()
  expect(confirmed).not.toHaveBeenCalled()
})
