// AI 编程助手（DeepSeek Harness）基于现有 Codex 测试风格辅助编写。
// 以下响应均为虚构教学样例，仅用于前端组件测试；运行页始终请求后端，测试不写入原始问询、会话凭据或浏览器持久存储。
import axios from 'axios'
import { createApp, h, nextTick, reactive } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import App from '../src/App.vue'
import IntakeChat from '../src/features/intake/IntakeChat.vue'
import type { State } from '../src/api/triage'

const department = { id: 1, name: '内科' }
const dermatology = { id: 3, name: '皮肤科' }
const initial: State = {
  revision: 0, phase: 'ASKING', question: '请描述您的主要症状。', symptom: '', duration: '', extra: '',
  recommended: null, department: null, departments: [], slots: [], selected: null, confirmationId: null, receipt: null,
}
const symptomState: State = { ...initial, revision: 1, symptom: '咳嗽', question: '咳嗽持续多久了？' }
const durationState: State = { ...symptomState, revision: 2, duration: '3天', question: '还有其他伴随情况吗？' }
const recommended: State = {
  ...durationState, revision: 3, phase: 'RECOMMENDED', extra: '没有', question: '信息已齐全，请确认推荐科室。',
  recommended: department, departments: [department],
}
const rashRecommended: State = {
  ...initial, revision: 1, phase: 'RECOMMENDED', symptom: '皮疹', duration: '2天', extra: '没有',
  question: '信息已齐全，请确认推荐科室。', recommended: dermatology, departments: [dermatology, department],
}
const urgent: State = {
  ...initial, revision: 1, phase: 'URGENT',
  question: '请停止线上导诊。如遇紧急情况，请立即寻求急救帮助，中国大陆请拨打 120。',
}
const token = crypto.randomUUID()
const fresh = { token, state: initial }

const request = vi.fn()
const mounted: { app: ReturnType<typeof createApp>; host: HTMLElement }[] = []
let root: HTMLElement

beforeEach(() => {
  request.mockReset()
  vi.spyOn(axios, 'request').mockImplementation(request)
  document.body.innerHTML = ''
  root = document.createElement('div')
})

afterEach(() => {
  for (const item of mounted.splice(0)) item.app.unmount()
  document.body.innerHTML = ''
})

function track(app: ReturnType<typeof createApp>, host: HTMLElement) {
  document.body.appendChild(host)
  mounted.push({ app, host })
}

async function openApp() {
  const host = root
  const app = createApp(App)
  track(app, host)
  app.mount(host)
  await settle()
  return host
}

function mountIntake(state: State, onSend: (text: string) => void = () => {}) {
  const host = document.createElement('div')
  const props = reactive({ state, locked: false, thinking: false })
  const app = createApp({
    setup: () => () => h(IntakeChat, {
      state: props.state, locked: props.locked, thinking: props.thinking, onSend,
    }),
  })
  track(app, host)
  app.mount(host)
  return { host, props }
}

function reply(...data: unknown[]) {
  for (const body of data) request.mockResolvedValueOnce({ data: body })
}

function findButton(host: HTMLElement, label: string) {
  const item = [...host.querySelectorAll('button')].find(el => el.textContent?.trim() === label)
  if (!item) throw new Error('未找到按钮 ' + label)
  return item as HTMLButtonElement
}

function quickLabels(host: HTMLElement) {
  return [...host.querySelectorAll('.examples button')].map(el => el.textContent?.trim() ?? '')
}

function fieldText(host: HTMLElement, field: string) {
  return host.querySelector(`.summary-item[data-field="${field}"]`)?.textContent ?? ''
}

async function settle() {
  await new Promise(resolve => setTimeout(resolve, 0))
  await nextTick()
  await nextTick()
}

function enter(host: HTMLElement, value: string) {
  const area = host.querySelector('textarea')
  if (!area) throw new Error('未找到问询输入框')
  area.value = value
  area.dispatchEvent(new Event('input'))
  area.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
}

it('逐轮输入“咳嗽”“3天”“没有”：摘要按服务端字段逐项标记已填与待补并进入科室推荐', async () => {
  reply(fresh, symptomState, durationState, recommended)
  const host = await openApp()
  expect(request).toHaveBeenCalledTimes(1)
  expect(host.querySelector('.intake-summary')).toBeNull()

  enter(host, '咳嗽')
  await settle()
  expect(request.mock.calls[1][0]).toMatchObject({
    url: '/api/v1/triage/messages', method: 'post', data: { revision: 0, text: '咳嗽' },
  })
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(host.querySelector('.summary-item[data-field="symptom"]')?.classList.contains('pending')).toBe(false)
  expect(fieldText(host, 'duration')).toContain('待补')
  expect(fieldText(host, 'extra')).toContain('待补')
  expect(host.querySelectorAll('.summary-item.pending')).toHaveLength(2)
  expect(host.querySelector('.summary-hint')?.textContent).toContain('时长、伴随情况')
  expect(quickLabels(host)).toEqual(['今天', '3天', '1周'])
  expect(host.querySelector('.history')?.textContent).toContain(symptomState.question)

  enter(host, '3天')
  await settle()
  expect(request.mock.calls[2][0].data).toEqual({ revision: 1, text: '3天' })
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(fieldText(host, 'duration')).toContain('3天')
  expect(host.querySelector('.summary-item[data-field="duration"]')?.classList.contains('pending')).toBe(false)
  expect(fieldText(host, 'extra')).toContain('待补')
  expect(host.querySelector('.summary-hint')?.textContent).toContain('伴随情况')
  expect(host.querySelector('.summary-hint')?.textContent).not.toContain('时长')
  expect(quickLabels(host)).toEqual(['没有', '发热', '头痛'])

  enter(host, '没有')
  await settle()
  expect(request.mock.calls[3][0].data).toEqual({ revision: 2, text: '没有' })
  expect(request).toHaveBeenCalledTimes(4)
  expect(host.querySelector('.recommended h2')?.textContent).toBe('内科')
  expect(host.querySelector('.intake-summary')).toBeNull()
  expect(host.innerHTML).not.toContain(token)
})

it('新会话一次输入“皮疹两天，无其他不适”只发一条消息并直接显示推荐科室', async () => {
  reply({ token: crypto.randomUUID(), state: initial }, rashRecommended)
  const host = await openApp()
  enter(host, '皮疹两天，无其他不适')
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(request.mock.calls[1][0]).toMatchObject({
    url: '/api/v1/triage/messages', method: 'post', data: { revision: 0, text: '皮疹两天，无其他不适' },
  })
  expect(host.querySelector('.recommended h2')?.textContent).toBe('皮肤科')
  expect([...host.querySelectorAll('.summary-card dd')].map(el => el.textContent?.trim()))
    .toEqual(['皮疹', '2天', '没有'])
})

it('点击快捷回复后焦点回到输入框，新的服务端追问在礼貌朗读区更新', async () => {
  reply(fresh, symptomState)
  const host = await openApp()
  const live = () => host.querySelector('.intake [aria-live="polite"]')
  expect(live()?.textContent).toContain(initial.question)

  const shortcut = findButton(host, '咳嗽')
  shortcut.focus()
  expect(document.activeElement).toBe(shortcut)
  shortcut.click()
  await settle()
  expect(request.mock.calls[1][0].data).toEqual({ revision: 0, text: '咳嗽' })
  expect(live()?.textContent).toContain(symptomState.question)
  expect(live()?.getAttribute('aria-atomic')).toBe('true')
  expect(document.activeElement).toBe(host.querySelector('textarea'))
})

it('发送中禁用输入和快捷回复，连续回车只提交一次消息', async () => {
  reply(fresh)
  const host = await openApp()
  let release!: (value: { data: State }) => void
  request.mockReturnValueOnce(new Promise<{ data: State }>(resolve => { release = resolve }))

  enter(host, '咳嗽')
  enter(host, '咳嗽')
  await settle()
  expect(request.mock.calls.filter(([config]) => String(config.url).endsWith('/messages'))).toHaveLength(1)
  expect(request.mock.calls[1][0].data).toEqual({ revision: 0, text: '咳嗽' })
  const area = host.querySelector('textarea') as HTMLTextAreaElement
  expect(area.disabled).toBe(true)
  expect(host.querySelector<HTMLButtonElement>('.send')?.disabled).toBe(true)
  expect(findButton(host, '咳嗽').disabled).toBe(true)

  release({ data: symptomState })
  await settle()
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(area.disabled).toBe(false)
  expect(area.value).toBe('')
  expect(document.activeElement).toBe(area)
})

it('空白、纯空格和超过 200 字的输入在本地拦截，修改为正常回答后可继续', async () => {
  reply(fresh, symptomState)
  const host = await openApp()
  enter(host, '')
  await settle()
  expect(request).toHaveBeenCalledTimes(1)
  expect(host.querySelector('.error')?.textContent).toContain('请先输入模拟症状')
  enter(host, '   ')
  await settle()
  expect(request).toHaveBeenCalledTimes(1)
  expect(host.querySelector('textarea')?.value).toBe('   ')
  expect(host.querySelector<HTMLButtonElement>('.send')?.disabled).toBe(true)
  expect(host.querySelector('.error')?.textContent).toContain('请先输入模拟症状')
  const overlong = '咳'.repeat(201)
  enter(host, overlong)
  await settle()
  expect(request).toHaveBeenCalledTimes(1)
  expect(host.querySelector('.error')?.textContent).toContain('200 字以内')
  expect(host.querySelector('textarea')?.value).toBe(overlong)

  enter(host, '咳嗽')
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(host.querySelector('.error')).toBeNull()
})

it('联系方式等敏感输入不发送，改为模拟症状后才继续问询', async () => {
  reply(fresh, symptomState)
  const host = await openApp()
  enter(host, '我的电话是00000000000')
  await settle()
  expect(request).toHaveBeenCalledTimes(1)
  expect(host.querySelector('.error')?.textContent).toContain('请移除联系方式和身份信息')
  expect(host.querySelector('textarea')?.value).toBe('我的电话是00000000000')
  expect(host.querySelector('.intake-summary')).toBeNull()

  enter(host, '咳嗽')
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
})

it('断网时不推进摘要、保留回答，并通过原 revision 重试成功', async () => {
  reply(fresh)
  const host = await openApp()
  request.mockRejectedValueOnce(new Error('offline'))
  findButton(host, '咳嗽').click()
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(host.querySelector('[role="alert"].error')?.textContent).toContain('检查网络')
  const area = host.querySelector('textarea') as HTMLTextAreaElement
  expect(area.value).toBe('咳嗽')
  expect(area.disabled).toBe(false)
  expect(host.querySelector('.intake-summary')).toBeNull()
  expect(host.querySelector('.retry-hint')?.textContent).toContain('回答已保留')

  reply(symptomState)
  findButton(host, '重试发送').click()
  await settle()
  expect(request).toHaveBeenCalledTimes(3)
  expect(request.mock.calls[2][0]).toMatchObject({
    url: '/api/v1/triage/messages', method: 'post', data: { revision: 0, text: '咳嗽' },
  })
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(host.querySelector('.retry-hint')).toBeNull()
  expect(area.value).toBe('')
  expect(host.querySelector('[role="alert"].error')).toBeNull()
})

it('输入框已有未发送草稿时，重试仍发送上一次失败的快捷回复', async () => {
  reply(fresh)
  const host = await openApp()
  const area = host.querySelector('textarea') as HTMLTextAreaElement
  area.value = '皮疹'
  area.dispatchEvent(new Event('input'))
  await settle()

  request.mockRejectedValueOnce(new Error('offline'))
  findButton(host, '咳嗽').click()
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(area.value).toBe('皮疹')
  expect(host.querySelector('.retry-hint')).not.toBeNull()

  reply(symptomState)
  findButton(host, '重试发送').click()
  await settle()
  expect(request).toHaveBeenCalledTimes(3)
  expect(request.mock.calls[2][0]).toMatchObject({
    url: '/api/v1/triage/messages', method: 'post', data: { revision: 0, text: '咳嗽' },
  })
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(host.querySelector('.summary-item[data-field="duration"]')?.textContent).toContain('待补')
  expect(host.querySelector('.retry-hint')).toBeNull()
})

it('紧急症状中止普通问询与预约入口', async () => {
  reply(fresh, urgent)
  const host = await openApp()
  enter(host, '突发胸痛')
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(host.querySelector('h1')?.textContent).toContain('请优先处理紧急情况')
  expect(host.textContent).toContain(urgent.question)
  expect(host.querySelector('textarea, .examples, .recommended, .schedule, .confirm')).toBeNull()
})

it('离开页面后新会话不残留旧问询摘要，后续消息使用新凭据和 revision 0', async () => {
  reply(fresh, symptomState)
  const host = await openApp()
  enter(host, '咳嗽')
  await settle()
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(host.querySelector('.history .answer')?.textContent).toBe('咳嗽')

  const nextToken = crypto.randomUUID()
  globalThis.dispatchEvent(new Event('pagehide'))
  reply({ token: nextToken, state: { ...initial, question: '新会话：请描述症状。' } })
  globalThis.dispatchEvent(new Event('pageshow'))
  await settle()
  expect(host.textContent).toContain('新会话：请描述症状。')
  expect(host.textContent).not.toContain('咳嗽持续多久了？')
  expect(host.querySelector('.intake-summary')).toBeNull()
  expect(host.querySelector('.history')).toBeNull()

  reply({ ...initial, revision: 1, symptom: '皮疹', question: '皮疹持续多久了？' })
  enter(host, '皮疹')
  await settle()
  const last = request.mock.calls.at(-1)?.[0]
  expect(last).toMatchObject({ url: '/api/v1/triage/messages', method: 'post', data: { revision: 0, text: '皮疹' } })
  expect(last?.headers.Authorization).toBe('Bearer ' + nextToken)
  expect(fieldText(host, 'symptom')).toContain('皮疹')
  expect(fieldText(host, 'symptom')).not.toContain('咳嗽')
  expect(localStorage.length + sessionStorage.length).toBe(0)
})

it('同一组件实例收到重置为 revision 0 的新会话时清空旧对话，不再回显旧摘要', async () => {
  const { host, props } = mountIntake({ ...initial, question: '第一会话问题。' })
  props.state = { ...initial, revision: 1, symptom: '咳嗽', question: '咳嗽多久了？' }
  await settle()
  expect(host.querySelector('.history .answer')?.textContent).toBe('咳嗽')

  props.state = { ...initial, revision: 0, question: '新会话问题。' }
  await settle()
  expect(host.querySelector('.history')).toBeNull()
  expect(host.querySelector('.summary-item')).toBeNull()

  props.state = { ...initial, revision: 1, symptom: '皮疹', question: '皮疹多久了？' }
  await settle()
  const answers = [...host.querySelectorAll('.history .answer')].map(el => el.textContent)
  expect(answers).toEqual(['皮疹'])
  expect(host.querySelector('.history')?.textContent).not.toContain('咳嗽')
})

it('摘要与快捷回复只依据服务端已采集字段，不按轮数或回答顺序推算', async () => {
  const { host, props } = mountIntake({ ...initial, revision: 7, symptom: '咳嗽', question: '还需要了解：持续多久？' })
  expect(host.querySelectorAll('.summary-item')).toHaveLength(3)
  expect(fieldText(host, 'symptom')).toContain('咳嗽')
  expect(fieldText(host, 'duration')).toContain('待补')
  expect(fieldText(host, 'extra')).toContain('待补')
  expect(host.querySelector('h1 small')?.textContent).toContain('已填 1 / 3 项')
  expect(quickLabels(host)).toEqual(['今天', '3天', '1周'])
  findButton(host, '换一组').click()
  await settle()
  expect(quickLabels(host)).toEqual(['2小时', '2天', '1个月'])

  props.state = { ...initial, revision: 8, duration: '3天', question: '还需要了解：主要症状？' }
  await settle()
  expect(fieldText(host, 'symptom')).toContain('待补')
  expect(fieldText(host, 'duration')).toContain('3天')
  expect(fieldText(host, 'extra')).toContain('待补')
  expect(host.querySelector('h1 small')?.textContent).toContain('已填 1 / 3 项')
  expect(quickLabels(host)).toEqual(['咳嗽', '喉咙痛', '眼睛痒'])

  props.state = {
    ...initial, revision: 9, symptom: '咳嗽', duration: '3天', extra: '没有', question: '请继续补充。',
  }
  await settle()
  expect(host.querySelector('.intake-summary')?.textContent).not.toContain('待补')
  expect(host.querySelector('.summary-count.done')?.textContent).toContain('三项齐全')
  expect(host.querySelector('.shortcuts')).toBeNull()
  expect(host.querySelector('.complete-note')?.textContent).toContain('已齐全')
})

it('沿用 send 事件：去空白后发送，同一帧连点只发送一次，父级未接管时下一帧恢复', async () => {
  const sent: string[] = []
  const { host } = mountIntake(initial, text => { sent.push(text) })
  const area = host.querySelector('textarea') as HTMLTextAreaElement
  area.value = '  咳嗽  '
  area.dispatchEvent(new Event('input'))
  await nextTick()
  const send = host.querySelector<HTMLButtonElement>('.send') as HTMLButtonElement
  send.click()
  send.click()
  await settle()
  expect(sent).toEqual(['咳嗽'])
  expect(area.disabled).toBe(false)
  expect(host.querySelector('.error')).toBeNull()

  area.value = '皮疹'
  area.dispatchEvent(new Event('input'))
  area.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
  await settle()
  expect(sent).toEqual(['咳嗽', '皮疹'])
})

it('恰好 200 字可发送，201 字被拦截且修改后提示清除', async () => {
  const sent: string[] = []
  const { host } = mountIntake(initial, text => { sent.push(text) })
  const area = host.querySelector('textarea') as HTMLTextAreaElement
  const exactly = '咳'.repeat(200)
  area.value = exactly
  area.dispatchEvent(new Event('input'))
  area.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
  await settle()
  expect(sent).toEqual([exactly])

  area.value = '咳'.repeat(201)
  area.dispatchEvent(new Event('input'))
  area.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
  await settle()
  expect(sent).toHaveLength(1)
  expect(host.querySelector('.error')?.textContent).toContain('200 字以内')

  area.value = '咳嗽'
  area.dispatchEvent(new Event('input'))
  await settle()
  expect(host.querySelector('.error')).toBeNull()
})
