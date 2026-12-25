// AI 辅助编写。覆盖 D3（T05）科室推荐区分、教学专长范围、改选返回、推荐异常、防连点、失败恢复与键盘操作，仅使用虚构教学数据。
import axios from 'axios'
import { createApp, h, nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../src/App.vue'
import type { Slot, State } from '../src/api/triage'
import DepartmentChoice from '../src/features/department/DepartmentChoice.vue'

const internal = { id: 1, name: '内科' }
const surgery = { id: 2, name: '外科' }
const dermatology = { id: 3, name: '皮肤科' }
const ent = { id: 4, name: '耳鼻喉科' }
const disabledDepartment = { id: 99, name: '停用科室' }

const internalSlot: Slot = {
  id: 42,
  departmentId: internal.id,
  doctorName: '模拟林沐',
  title: '主治医师',
  specialty: '呼吸与咳嗽',
  date: '2030-08-21',
  period: '上午 08:30–10:00',
  remaining: 2,
  fee: 12,
}
const surgerySlot: Slot = {
  id: 77,
  departmentId: surgery.id,
  doctorName: '模拟吴岚',
  title: '副主任医师',
  specialty: '普外与腹部不适',
  date: '2030-08-22',
  period: '上午 10:30–12:00',
  remaining: 8,
  fee: 22,
}

const initial: State = {
  revision: 0,
  phase: 'ASKING',
  question: '主要症状是什么？',
  symptom: '',
  duration: '',
  extra: '',
  recommended: null,
  department: null,
  departments: [],
  slots: [],
  selected: null,
  confirmationId: null,
  receipt: null,
}
const duration: State = { ...initial, revision: 1, symptom: '咳嗽', question: '持续多久了？' }
const extra: State = { ...duration, revision: 2, duration: '3天', question: '有伴随症状吗？' }
const recommended: State = {
  ...extra,
  revision: 3,
  phase: 'RECOMMENDED',
  extra: '没有',
  question: '推荐参考内科就诊。',
  recommended: internal,
  departments: [internal, surgery, dermatology, ent],
}
const choosingInternal: State = {
  ...recommended,
  revision: 4,
  phase: 'CHOOSING',
  question: '请选择可用号源。',
  department: internal,
  slots: [internalSlot],
}
const confirmationIdInternal = 'confirm-demo-department-slot-42'
const pendingInternal: State = {
  ...choosingInternal,
  revision: 5,
  phase: 'PENDING',
  selected: internalSlot,
  confirmationId: confirmationIdInternal,
}
const choosingSurgery: State = {
  ...recommended,
  revision: 6,
  phase: 'CHOOSING',
  question: '请选择可用号源。',
  department: surgery,
  slots: [surgerySlot],
  selected: null,
  confirmationId: null,
}

const sessionToken = 'demo-session-token-never-display'
const request = vi.fn()
let root: HTMLDivElement
let mounted: ReturnType<typeof createApp> | null = null

function resetMount() {
  mounted?.unmount()
  mounted = null
  root.innerHTML = ''
}

async function settle() {
  await new Promise(resolve => setTimeout(resolve, 0))
  await nextTick()
}

function button(label: string, container: ParentNode = root) {
  const item = [...container.querySelectorAll('button')].find(el => el.textContent?.trim() === label)
  if (!item) throw new Error('未找到按钮 ' + label)
  return item as HTMLButtonElement
}

function reply(...bodies: unknown[]) {
  for (const data of bodies) request.mockResolvedValueOnce({ data })
}

function mountDepartment(state: State, locked = false) {
  const onChoose = vi.fn()
  mounted = createApp({
    render: () => h(DepartmentChoice, { state, locked, onChoose }),
  })
  mounted.mount(root)
  return onChoose
}

async function openToDepartment(state: State = recommended) {
  mounted = createApp(App)
  reply({ token: sessionToken, state: initial }, duration, extra, state)
  mounted.mount(root)
  await settle()
  for (const label of ['咳嗽', '3天', '没有']) {
    button(label).click()
    await settle()
  }
}

beforeEach(() => {
  request.mockReset()
  vi.spyOn(axios, 'request').mockImplementation(request)
  root = document.createElement('div')
  document.body.appendChild(root)
})

afterEach(() => {
  mounted?.unmount()
  mounted = null
  root.remove()
})

describe('T05 科室推荐与自主改选', () => {
  it('展示本次摘要与教学专长范围；采纳推荐提交有效科室且不触发挂号', async () => {
    await openToDepartment()

    const text = root.textContent ?? ''
    for (const expected of [
      '本次问询摘要',
      '咳嗽',
      '3天',
      '没有',
      'AI 推荐科室',
      '呼吸与咳嗽',
      '消化与腹痛',
      '心血管与血压',
      '普外与腹部不适',
      '外伤与扭伤',
      '湿疹与瘙痒',
      '不构成诊断',
    ]) {
      expect(text).toContain(expected)
    }
    expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
    expect(root.querySelector('.recommended .tag.is-recommended')?.textContent).toBe('AI 推荐')
    expect(root.querySelector('.recommended .tag.is-selected')).toBeNull()
    expect(root.querySelector('.recommended')?.textContent).toContain('推荐参考内科就诊。')
    const alternatives = root.querySelector('.dept-grid')
    for (const name of ['外科', '皮肤科', '耳鼻喉科']) expect(alternatives?.textContent).toContain(name)
    expect(root.innerHTML).not.toContain(sessionToken)

    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
    reply(choosingInternal)
    button('查看出诊医生').click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/departments/select',
      method: 'post',
      data: { revision: 3, departmentId: internal.id },
    })
    expect(root.textContent).toContain('内科 · 选择医生')
    expect(root.textContent).toContain('模拟林沐')
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
  })

  it('返回重选后突出上次选择；改选有效科室后清除旧医生与确认信息，不触发挂号', async () => {
    await openToDepartment()
    reply(choosingInternal)
    button('查看出诊医生').click()
    await settle()

    reply(pendingInternal)
    button('选择').click()
    await settle()
    expect(root.textContent).toContain('核对挂号信息')
    expect(root.textContent).toContain('模拟林沐')
    expect(root.innerHTML).not.toContain(confirmationIdInternal)

    button('重选医生').click()
    await settle()
    button('重新选科').click()
    await settle()

    expect(root.textContent).toContain('选择就诊科室')
    expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
    expect(root.querySelector('.recommended .tag.is-recommended')?.textContent).toBe('AI 推荐')
    expect(root.querySelector('.recommended .tag.is-selected')?.textContent).toBe('上次选择')
    expect(root.textContent).toContain('返回重选')
    expect(root.textContent).toContain('上次实际选择为「内科」')
    expect(root.textContent).toContain('不会自动提交挂号')

    reply(choosingSurgery)
    button('外科').click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/departments/select',
      method: 'post',
      data: { revision: 5, departmentId: surgery.id },
    })
    expect(root.textContent).toContain('外科 · 选择医生')
    expect(root.textContent).toContain('模拟吴岚')
    expect(root.textContent).not.toContain('模拟林沐')
    expect(root.textContent).not.toContain('核对挂号信息')
    expect(root.innerHTML).not.toContain(confirmationIdInternal)
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
  })

  it('返回重选时区分 AI 推荐与本人上次选择，并在推荐科室与上次选择一致时同时标注', async () => {
    mountDepartment({ ...choosingSurgery, phase: 'CHOOSING' })
    await nextTick()

    expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
    expect(root.querySelector('.recommended .tag.is-recommended')?.textContent).toBe('AI 推荐')
    expect(root.querySelector('.recommended .tag.is-selected')).toBeNull()
    const surgeryCard = [...root.querySelectorAll('.dept-card')].find(card => card.textContent?.includes('外科'))
    expect(surgeryCard?.querySelector('.tag.is-selected')?.textContent).toBe('上次选择')
    expect(surgeryCard?.querySelector('.tag.is-recommended')).toBeNull()
    expect(root.textContent).toContain('返回重选')
    expect(root.textContent).toContain('上次实际选择为「外科」')
    expect(root.textContent).not.toContain('AI 推荐说明：')

    resetMount()
    mountDepartment({ ...choosingInternal, phase: 'CHOOSING' })
    await nextTick()

    expect(root.querySelector('.recommended .tag.is-recommended')?.textContent).toBe('AI 推荐')
    expect(root.querySelector('.recommended .tag.is-selected')?.textContent).toBe('上次选择')
    expect(root.textContent).toContain('上次实际选择为「内科」')
  })

  it('推荐缺失、推荐不在有效目录或科室目录为空时给出明确提示且只允许选择有效科室', async () => {
    const onChoose = mountDepartment({ ...recommended, recommended: null })
    await nextTick()

    expect(root.querySelector('.recommended')).toBeNull()
    expect(root.textContent).toContain('本次暂无 AI 推荐')
    expect(root.textContent).toContain('待自行选择')
    for (const name of ['内科', '外科', '皮肤科', '耳鼻喉科']) {
      expect(root.querySelector('.dept-grid')?.textContent).toContain(name)
    }
    button('外科').click()
    expect(onChoose).toHaveBeenCalledTimes(1)
    expect(onChoose).toHaveBeenCalledWith(surgery.id)

    resetMount()
    const onInvalid = mountDepartment({ ...recommended, recommended: disabledDepartment, departments: [internal, surgery] })
    await nextTick()

    expect(root.querySelector('.recommended')).toBeNull()
    expect(root.textContent).toContain('AI 推荐已失效')
    expect(root.textContent).not.toContain('停用科室')
    expect(root.querySelectorAll('.dept-card')).toHaveLength(2)
    const cardButtons = [...root.querySelectorAll('.dept-card button')] as HTMLButtonElement[]
    cardButtons[1].click()
    expect(onInvalid).toHaveBeenCalledTimes(1)
    expect(onInvalid).toHaveBeenCalledWith(surgery.id)

    resetMount()
    const onEmpty = mountDepartment({ ...recommended, recommended: null, departments: [] })
    await nextTick()

    expect(root.textContent).toContain('暂无可选科室')
    expect(root.querySelectorAll('button')).toHaveLength(0)
    expect(onEmpty).not.toHaveBeenCalled()
  })

  it('提交期间防连点，加载失败后恢复可重试', async () => {
    await openToDepartment()

    request.mockRejectedValueOnce(new Error('offline'))
    const action = button('查看出诊医生')
    action.click()
    action.click()
    await settle()

    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/departments/select'))).toHaveLength(1)
    expect(root.textContent).toContain('未能完成这一步，请检查网络后重试。')
    expect(root.textContent).toContain('选择就诊科室')
    expect(button('查看出诊医生').disabled).toBe(false)

    reply(choosingInternal)
    button('查看出诊医生').click()
    await settle()

    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/departments/select'))).toHaveLength(2)
    expect(root.textContent).toContain('内科 · 选择医生')
    expect(root.textContent).toContain('模拟林沐')
  })

  it('科室切换遇到 409 时先核对服务端状态，再按最新推荐恢复选择', async () => {
    await openToDepartment()

    request.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { code: 'STALE_REVISION', message: '会话已变更' } },
    })
    reply({
      ...recommended,
      revision: 10,
      recommended: dermatology,
      question: '最新推荐参考皮肤科就诊。',
    })
    button('查看出诊医生').click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({ url: '/api/v1/triage/state', method: 'get' })
    expect(root.textContent).toContain('会话或号源已更新')
    expect(root.querySelector('.recommended h2')?.textContent).toBe('皮肤科')

    const dermatologySlot: Slot = {
      ...internalSlot,
      id: 55,
      departmentId: dermatology.id,
      doctorName: '模拟苏禾',
      specialty: '湿疹与瘙痒',
    }
    reply({
      ...choosingInternal,
      revision: 11,
      department: dermatology,
      slots: [dermatologySlot],
    })
    button('查看出诊医生').click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/departments/select',
      data: { revision: 10, departmentId: dermatology.id },
    })
    expect(root.textContent).toContain('皮肤科 · 选择医生')
    expect(root.textContent).toContain('模拟苏禾')
  })

  it('所有操作使用原生按钮并可依次聚焦；锁定时禁用且不发出选择', async () => {
    const onChoose = mountDepartment(recommended)
    await nextTick()

    const actionButtons = [...root.querySelectorAll('button')] as HTMLButtonElement[]
    expect(actionButtons.map(item => item.textContent?.trim())).toEqual(['查看出诊医生', '外科', '皮肤科', '耳鼻喉科'])
    for (const item of actionButtons) {
      expect(item.type).toBe('button')
      expect(item.tabIndex).toBe(0)
      expect(item.disabled).toBe(false)
      item.focus()
      expect(document.activeElement).toBe(item)
    }
    expect(actionButtons[1].getAttribute('aria-label')).toBe('选择外科并查看出诊医生')

    actionButtons[1].click()
    actionButtons[1].click()
    expect(onChoose).toHaveBeenCalledTimes(1)
    expect(onChoose).toHaveBeenCalledWith(surgery.id)

    resetMount()
    const onLocked = mountDepartment(recommended, true)
    await nextTick()

    expect(root.textContent).toContain('处理中')
    const lockedButtons = [...root.querySelectorAll('button')] as HTMLButtonElement[]
    expect(lockedButtons.length).toBeGreaterThan(0)
    expect(lockedButtons.every(item => item.disabled)).toBe(true)
    lockedButtons[0].click()
    expect(onLocked).not.toHaveBeenCalled()
  })
})
