// Codex 辅助编写。以下模拟响应仅用于前端组件测试，运行页始终请求后端。
import axios from 'axios'
import { createApp, nextTick } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import App from '../src/App.vue'
import type { State } from '../src/api/triage'

const department = { id: 1, name: '内科' }
const alternative = { id: 2, name: '外科' }
const slot = {
  id: 42, departmentId: 1, doctorName: '模拟林沐', title: '主治医师', specialty: '呼吸与咳嗽',
  date: '2030-08-21', period: '上午', remaining: 2, fee: 12,
}
const initial: State = {
  revision: 0, phase: 'ASKING', question: '主要症状是什么？', symptom: '', duration: '', extra: '',
  recommended: null, department: null, departments: [], slots: [], selected: null, confirmationId: null, receipt: null,
}
const duration: State = { ...initial, revision: 1, symptom: '咳嗽', question: '持续多久了？' }
const extra: State = { ...duration, revision: 2, duration: '3天', question: '有伴随症状吗？' }
const recommended: State = {
  ...extra, revision: 3, phase: 'RECOMMENDED', extra: '没有', question: '推荐内科。',
  recommended: department, departments: [department, alternative],
}
const choosing: State = {
  ...recommended, revision: 4, phase: 'CHOOSING', question: '请选择可用号源。', department, slots: [slot],
}
const pending: State = {
  ...choosing, revision: 5, phase: 'PENDING', selected: slot, confirmationId: crypto.randomUUID(),
}
const booked: State = {
  ...pending, revision: 6, phase: 'BOOKED',
  receipt: { ...slot, slotId: slot.id, number: 'DEMO-TEST', departmentName: department.name },
}
const token = crypto.randomUUID()
const fresh = { token, state: initial }
const request = vi.fn()
const root = document.createElement('div')
let app: ReturnType<typeof createApp>
beforeEach(() => {
  request.mockReset()
  vi.spyOn(axios, 'request').mockImplementation(request)
  app = createApp(App)
})
afterEach(() => { app.unmount() })
function reply(...data: unknown[]) {
  for (const body of data) request.mockResolvedValueOnce({ data: body })
}
function reject(status: number) {
  request.mockRejectedValueOnce({ isAxiosError: true, response: { status } })
}
function button(name: string) {
  const item = [...root.querySelectorAll('button')].find(el => el.textContent.trim() === name)
  if (!item) throw new Error('未找到按钮 ' + name)
  return item
}
async function settle() {
  await new Promise(resolve => setTimeout(resolve, 0))
  await nextTick()
}
async function open() {
  app.mount(root)
  await settle()
}
async function click(...labels: string[]) {
  for (const label of labels) {
    button(label).click()
    await settle()
  }
}
async function toReview() {
  reply(fresh, duration, extra, recommended, choosing, pending)
  await open()
  await click('咳嗽', '3天', '没有', '查看出诊医生', '选择')
}
function enter(text: string) {
  const input = root.querySelector('textarea')!
  input.value = text
  input.dispatchEvent(new Event('input'))
  input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
}

it('三轮问询后核对完整信息，连点确认只提交一次，显示服务端回执', async () => {
  await toReview()
  expect(request.mock.calls.map(([config]) => config.data)).toEqual([
    {}, { revision: 0, text: '咳嗽' }, { revision: 1, text: '3天' }, { revision: 2, text: '没有' },
    { revision: 3, departmentId: 1 }, { revision: 4, slotId: 42 },
  ])
  const details = root.querySelector('dl')?.textContent
  for (const label of ['内科', '模拟林沐', '2030-08-21', '上午', '¥12.00']) expect(details).toContain(label)
  expect(root.textContent).not.toContain('模拟挂号成功')
  expect(root.innerHTML).not.toContain(token)
  expect(root.innerHTML).not.toContain(pending.confirmationId)
  reply(booked)
  const confirm = button('确认模拟挂号')
  confirm.click()
  confirm.click()
  await settle()
  expect(request).toHaveBeenCalledTimes(7)
  expect(request.mock.calls[6][0]).toMatchObject({
    url: '/api/v1/triage/confirm', method: 'post',
    data: { revision: 5, confirmationId: pending.confirmationId, confirmed: true },
  })
  for (const [config] of request.mock.calls.slice(1)) {
    expect(config.headers.Authorization).toBe('Bearer ' + token)
  }
  expect(root.textContent).toContain('模拟挂号成功')
  expect(root.textContent).toContain('DEMO-TEST')
  expect(root.querySelector('.confirm button')).toBeNull()
  expect(localStorage.length + sessionStorage.length).toBe(0)
  reply(null, { token: crypto.randomUUID(), state: initial })
  await click('开始新的导诊')
  expect(request.mock.calls[7][0]).toMatchObject({ url: '/api/v1/triage/sessions/current', method: 'delete' })
  expect(request.mock.calls[8][0].headers).not.toHaveProperty('Authorization')
  expect(root.textContent).not.toContain('DEMO-TEST')
})

it('支持改选科室和刷新，无号时没有选择或确认按钮', async () => {
  await toReview()
  const changed = { ...choosing, department: alternative, slots: [], revision: 6 }
  reply(changed, { ...changed, revision: 7 })
  await click('重选医生', '重新选科', '外科', '刷新号源')
  expect(request.mock.calls.slice(-2).map(([config]) => config.data)).toEqual([
    { revision: 5, departmentId: 2 }, { revision: 6, departmentId: 2 },
  ])
  expect(root.textContent).toContain('近期暂无可用号源')
  expect(root.querySelector('.doctor, .confirm')).toBeNull()
})

it('输入联系方式在本地拦截，回复仅显示服务器归纳内容', async () => {
  reply(fresh, duration)
  await open()
  enter('00000000000')
  await settle()
  expect(request).toHaveBeenCalledTimes(1)
  expect(root.textContent).toContain('移除联系方式')
  enter('模拟描述一段略长的咳嗽情况')
  await settle()
  expect(root.querySelector('.answer')?.textContent).toBe('咳嗽')
  expect(root.textContent).not.toContain('略长')
  expect(root.querySelector('textarea')?.value).toBe('')
})

it('一句回答包含两项时只回顾真实提问，补充剩余一项即可选科', async () => {
  reply(fresh, { ...extra, revision: 1 }, { ...recommended, revision: 2 })
  await open()
  enter('咳嗽3天')
  await settle()
  expect(root.querySelectorAll('.history .assistant')).toHaveLength(2)
  expect(root.querySelector('.history .answer')?.textContent).toBe('咳嗽 · 3天')
  expect(root.querySelector('.history')?.textContent).not.toContain(duration.question)
  await click('没有')
  expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
})

it('一次给出全部模拟信息，直接展示推荐科室', async () => {
  reply(fresh, { ...recommended, revision: 1 })
  await open()
  enter('咳嗽3天，无其他伴随症状')
  await settle()
  expect(request).toHaveBeenCalledTimes(2)
  expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
})

it('紧急分支终止问询，禁止继续预约', async () => {
  reply(fresh, { ...initial, revision: 1, phase: 'URGENT', question: '教学紧急提示' })
  await open()
  enter('突发胸痛')
  await settle()
  expect(root.textContent).toContain('教学紧急提示')
  expect(root.querySelector('textarea, .examples, .recommended, .schedule, .confirm')).toBeNull()
})

it('模型不可用时显示重试，成功重连后由服务器开始问询', async () => {
  reject(503)
  reply(fresh)
  await open()
  expect(root.textContent).toContain('模型服务')
  expect(root.querySelector('textarea')).toBeNull()
  await click('重新连接')
  expect(root.querySelector('textarea')).not.toBeNull()
})

it('会话失效后清空当前预约，再次创建会话不发送旧凭据', async () => {
  await toReview()
  reject(401)
  reply(fresh)
  await click('确认模拟挂号')
  expect(root.textContent).toContain('会话已过期')
  expect(root.textContent).not.toContain('模拟林沐')
  await click('重新连接')
  expect(request.mock.calls.at(-1)?.[0].headers).not.toHaveProperty('Authorization')
})

it('号源失效自动查询状态，整科满号时隐藏班次并允许刷新或改选', async () => {
  await toReview()
  reject(409)
  reply({ ...choosing, revision: 6, slots: [{ ...slot, remaining: 0 }] })
  await click('确认模拟挂号')
  expect(request.mock.calls.at(-1)?.[0]).toMatchObject({ url: '/api/v1/triage/state', method: 'get' })
  expect(root.textContent).toContain('号源已更新')
  expect(root.textContent).toContain('本科室近期暂无可用号源')
  expect(root.querySelector('.doctor')).toBeNull()
  expect(button('刷新号源').disabled).toBe(false)
  expect(button('重新选科').disabled).toBe(false)
  expect(root.querySelector('.confirm')).toBeNull()
})

it('确认遇到网络中断，先核对状态，禁止直接重发', async () => {
  await toReview()
  request.mockRejectedValueOnce(new Error('offline'))
  reply(booked)
  await click('确认模拟挂号')
  expect(button('确认模拟挂号').disabled).toBe(true)
  expect(root.textContent).not.toContain('模拟挂号成功')
  await click('核对最新状态')
  expect(root.textContent).toContain('DEMO-TEST')
  expect(request.mock.calls.filter(([config]) => config.url.endsWith('/confirm'))).toHaveLength(1)
})

it.each([null, { ...booked.receipt, slotId: 999 }])('后端缺少回执或与所选时段不符时不展示成功', async receipt => {
  await toReview()
  reply({ ...booked, receipt })
  await click('确认模拟挂号')
  expect(root.textContent).not.toContain('模拟挂号成功')
  expect(button('确认模拟挂号').disabled).toBe(true)
})

it('离开页面清空会话，迟到的旧响应不覆盖新会话', async () => {
  reply(fresh)
  await open()
  let release!: (result: unknown) => void
  request.mockReturnValueOnce(new Promise(resolve => { release = resolve }))
  await click('咳嗽')
  globalThis.dispatchEvent(new Event('pagehide'))
  reply({ token: crypto.randomUUID(), state: { ...initial, question: '新会话问题' } })
  globalThis.dispatchEvent(new Event('pageshow'))
  await settle()
  release({ data: duration })
  await settle()
  expect(request.mock.calls[1][0].signal.aborted).toBe(true)
  expect(root.textContent).toContain('新会话问题')
  expect(root.querySelector('.history')).toBeNull()
})
