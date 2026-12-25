// AI 辅助编写。覆盖 D4（T06）排班展示、日期与午别筛选、刷新、无号区分、防连点、换科隔离与失效恢复，仅使用虚构教学数据。
import axios from 'axios'
import { createApp, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../src/App.vue'
import type { Slot, State } from '../src/api/triage'
import DoctorSchedule from '../src/features/doctors/DoctorSchedule.vue'

const internal = { id: 1, name: '内科' }
const surgery = { id: 2, name: '外科' }

const slotA: Slot = {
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
const slotB: Slot = {
  id: 43,
  departmentId: internal.id,
  doctorName: '模拟周清',
  title: '副主任医师',
  specialty: '气道评估',
  date: '2030-08-21',
  period: '上午 10:30–12:00',
  remaining: 8,
  fee: 22,
}
const slotC: Slot = {
  id: 44,
  departmentId: internal.id,
  doctorName: '模拟陈安',
  title: '主任医师',
  specialty: '心血管与血压',
  date: '2030-08-21',
  period: '下午 14:00–16:00',
  remaining: 6,
  fee: 30,
}
const slotD: Slot = {
  id: 45,
  departmentId: internal.id,
  doctorName: '模拟林沐',
  title: '主治医师',
  specialty: '呼吸与咳嗽',
  date: '2030-08-22',
  period: '上午 08:30–10:00',
  remaining: 10,
  fee: 12,
}
const slotE: Slot = {
  id: 46,
  departmentId: internal.id,
  doctorName: '模拟陈安',
  title: '主任医师',
  specialty: '心血管与血压',
  date: '2030-08-22',
  period: '下午 14:00–16:00',
  remaining: 0,
  fee: 30,
}
const slotF: Slot = {
  id: 77,
  departmentId: surgery.id,
  doctorName: '模拟吴岚',
  title: '副主任医师',
  specialty: '普外与腹部不适',
  date: '2030-08-25',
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
  departments: [internal, surgery],
}
const choosingAll: State = {
  ...recommended,
  revision: 4,
  phase: 'CHOOSING',
  question: '请选择可用号源。',
  department: internal,
  slots: [slotA, slotB, slotC, slotD, slotE],
}
const confirmationIdB = 'confirm-demo-slot-43'
const pendingSlotB: State = {
  ...choosingAll,
  revision: 5,
  phase: 'PENDING',
  selected: slotB,
  confirmationId: confirmationIdB,
}

const sessionToken = 'demo-session-token-never-display'
const request = vi.fn()
let root: HTMLDivElement
let mounted: ReturnType<typeof createApp> | null = null

async function settle() {
  await new Promise(resolve => setTimeout(resolve, 0))
  await nextTick()
}

function button(label: string, container: ParentNode = root) {
  const item = [...container.querySelectorAll('button')].find(el => el.textContent?.trim() === label)
  if (!item) throw new Error('未找到按钮 ' + label)
  return item as HTMLButtonElement
}

function filterButton(label: string) {
  const item = [...root.querySelectorAll('.filter-options button')].find(el => el.textContent?.trim() === label)
  if (!item) throw new Error('未找到筛选按钮 ' + label)
  return item as HTMLButtonElement
}

function dateTabs() {
  return [...root.querySelectorAll('.dates button')] as HTMLButtonElement[]
}

function selectButtons() {
  return [...root.querySelectorAll('.slot-list > .doctor > button')] as HTMLButtonElement[]
}

function doctorNames() {
  return [...root.querySelectorAll('.slot-list .doctor .person strong')].map(el => el.textContent?.trim())
}

function reply(...bodies: unknown[]) {
  for (const data of bodies) request.mockResolvedValueOnce({ data })
}

async function openToDoctors(state: State = choosingAll) {
  mounted = createApp(App)
  reply({ token: sessionToken, state: initial }, duration, extra, recommended, state)
  mounted.mount(root)
  await settle()
  for (const label of ['咳嗽', '3天', '没有', '查看出诊医生']) {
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

describe('T06 出诊医生与排班选择', () => {
  it('按服务端顺序展示医生、专长、日期、时段、余号与费用，并支持切换日期', async () => {
    await openToDoctors()

    expect(root.textContent).toContain('内科 · 选择医生')
    expect(doctorNames()).toEqual(['模拟林沐', '模拟周清', '模拟陈安'])
    const tabs = dateTabs()
    expect(tabs).toHaveLength(2)
    expect(tabs[0].textContent).toContain('08/21')
    expect(tabs[1].textContent).toContain('08/22')
    expect(tabs[0].getAttribute('aria-pressed')).toBe('true')
    expect(tabs[1].getAttribute('aria-pressed')).toBe('false')

    const cards = [...root.querySelectorAll('.slot-list .doctor')]
    const first = cards[0].textContent?.replace(/\s+/g, ' ') ?? ''
    for (const expected of ['模拟林沐', '主治医师', '擅长 呼吸与咳嗽', '出诊日期 2030-08-21', '上午 08:30–10:00', '¥12.00', '余 2 号']) {
      expect(first).toContain(expected)
    }
    const third = cards[2].textContent?.replace(/\s+/g, ' ') ?? ''
    for (const expected of ['模拟陈安', '主任医师', '擅长 心血管与血压', '下午 14:00–16:00', '¥30.00', '余 6 号']) {
      expect(third).toContain(expected)
    }
    expect(selectButtons()).toHaveLength(3)
    expect(selectButtons().every(item => !item.disabled)).toBe(true)

    const requestsBefore = request.mock.calls.length
    tabs[1].click()
    await settle()

    expect(doctorNames()).toEqual(['模拟林沐'])
    const secondDay = [...root.querySelectorAll('.slot-list .doctor')].map(el => el.textContent?.replace(/\s+/g, ' ') ?? '')
    expect(secondDay[0]).toContain('余 10 号')
    expect(secondDay[0]).toContain('¥12.00')
    expect(secondDay[0]).toContain('出诊日期 2030-08-22')
    expect(secondDay).toHaveLength(1)
    expect(dateTabs()[1].getAttribute('aria-pressed')).toBe('true')
    expect(selectButtons()).toHaveLength(1)
    expect(selectButtons()[0].disabled).toBe(false)
    expect(request.mock.calls.length).toBe(requestsBefore)
    expect(root.textContent).not.toContain('模拟挂号成功')
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
  })

  it('全部 / 上午 / 下午按当前科室 slots 筛选并保留服务端顺序，切换筛选不重新请求', async () => {
    await openToDoctors({ ...choosingAll, slots: [slotA, slotB, slotC, slotD] })
    const requestsBefore = request.mock.calls.length

    expect(filterButton('全部').getAttribute('aria-pressed')).toBe('true')
    dateTabs()[1].click()
    await settle()
    expect(doctorNames()).toEqual(['模拟林沐'])

    filterButton('下午').click()
    await settle()
    expect(filterButton('下午').getAttribute('aria-pressed')).toBe('true')
    expect(filterButton('全部').getAttribute('aria-pressed')).toBe('false')
    expect(dateTabs()).toHaveLength(1)
    expect(dateTabs()[0].textContent).toContain('08/21')
    expect(dateTabs()[0].getAttribute('aria-pressed')).toBe('true')
    expect(doctorNames()).toEqual(['模拟陈安'])
    expect(root.textContent).toContain('下午 14:00–16:00')

    filterButton('上午').click()
    await settle()
    expect(dateTabs()).toHaveLength(2)
    expect(doctorNames()).toEqual(['模拟林沐', '模拟周清'])
    expect(root.textContent).toContain('已筛选：上午')

    filterButton('全部').click()
    await settle()
    expect(doctorNames()).toEqual(['模拟林沐', '模拟周清', '模拟陈安'])
    expect(request.mock.calls.length).toBe(requestsBefore)
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/slots/select'))).toHaveLength(0)
  })

  it('选择号源仅进入核对页并防连点，不提交挂号', async () => {
    await openToDoctors()
    const target = selectButtons()[1]
    reply(pendingSlotB)
    target.click()
    target.click()
    await settle()

    const slotCalls = request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/slots/select'))
    expect(slotCalls).toHaveLength(1)
    expect(slotCalls[0][0]).toMatchObject({
      url: '/api/v1/triage/slots/select',
      method: 'post',
      data: { revision: 4, slotId: slotB.id },
    })
    expect(root.textContent).toContain('核对挂号信息')
    for (const expected of ['内科', slotB.doctorName, slotB.date, slotB.period, '¥22.00']) {
      expect(root.textContent).toContain(expected)
    }
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
    expect(root.textContent).not.toContain('模拟挂号成功')
    expect(root.innerHTML).not.toContain(confirmationIdB)
  })

  it('刷新号源期间禁用操作并防连点，完成后按最新响应更新余号且保留当前筛选', async () => {
    await openToDoctors()
    filterButton('下午').click()
    await settle()
    expect(doctorNames()).toEqual(['模拟陈安'])

    let release!: (value: { data: State }) => void
    request.mockReturnValueOnce(new Promise(resolve => { release = resolve }))
    const refresh = button('刷新号源')
    refresh.click()
    refresh.click()
    await nextTick()

    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/departments/select'))).toHaveLength(2)
    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/departments/select',
      data: { revision: 4, departmentId: internal.id },
    })
    expect(root.textContent).toContain('正在更新排班')
    expect(root.textContent).toContain('更新中')
    expect(button('刷新号源').disabled).toBe(true)
    expect(button('重新选科').disabled).toBe(true)
    expect(filterButton('上午').disabled).toBe(true)
    expect(dateTabs().every(item => item.disabled)).toBe(true)
    expect(selectButtons().every(item => item.disabled)).toBe(true)

    release({
      data: {
        ...choosingAll,
        revision: 5,
        slots: [{ ...slotA, remaining: 1 }, slotB, { ...slotC, remaining: 1 }, slotD, slotE],
      },
    })
    await settle()

    expect(root.textContent).toContain('余 1 号')
    expect(root.textContent).not.toContain('余 6 号')
    expect(filterButton('下午').getAttribute('aria-pressed')).toBe('true')
    expect(dateTabs()[0].textContent).toContain('08/21')
    expect(doctorNames()).toEqual(['模拟陈安'])
    expect(selectButtons()[0].disabled).toBe(false)
  })

  it('刷新失败后保留当前筛选并恢复可重试', async () => {
    await openToDoctors()
    filterButton('上午').click()
    await settle()
    const before = request.mock.calls.length

    request.mockRejectedValueOnce(new Error('offline'))
    button('刷新号源').click()
    await settle()

    expect(request.mock.calls.length).toBe(before + 1)
    expect(root.textContent).toContain('未能完成这一步，请检查网络后重试。')
    expect(root.textContent).toContain('内科 · 选择医生')
    expect(button('刷新号源').disabled).toBe(false)
    expect(filterButton('上午').getAttribute('aria-pressed')).toBe('true')

    reply({ ...choosingAll, revision: 5, slots: [{ ...slotA, remaining: 9 }, slotB, slotC] })
    button('刷新号源').click()
    await settle()

    expect(root.textContent).toContain('余 9 号')
    expect(filterButton('上午').getAttribute('aria-pressed')).toBe('true')
  })

  // Codex 补充。模拟接口若混入余号为零的排班，统计和空态只考虑可预约班次。
  it('某个午别全满时仍可清除筛选，满号日期不计入总数', async () => {
    await openToDoctors({ ...choosingAll, slots: [slotA, slotE] })
    expect(dateTabs()).toHaveLength(1)
    expect(root.querySelector('.filter-count')?.textContent).toContain('本科室共 1 个')
    filterButton('下午').click()
    await settle()
    expect(root.textContent).toContain('当前筛选条件下暂无号源')
    expect(selectButtons()).toHaveLength(0)
    button('清除筛选').click()
    await settle()
    expect(doctorNames()).toEqual([slotA.doctorName])
  })

  it('仅剩零余号班次时提示整科无号，刷新后可恢复', async () => {
    await openToDoctors({ ...choosingAll, slots: [slotE] })
    expect(root.textContent).toContain('本科室近期暂无可用号源')
    expect(selectButtons()).toHaveLength(0)
    reply({ ...choosingAll, revision: 5, slots: [slotE, slotC] })
    button('刷新号源').click()
    await settle()
    expect(root.textContent).not.toContain('本科室近期暂无可用号源')
    expect(dateTabs()).toHaveLength(1)
    expect(selectButtons()).toHaveLength(1)
    expect(selectButtons()[0].disabled).toBe(false)
  })

  it('区分筛选无结果与整科无号，分别支持清除筛选、刷新与改选', async () => {
    await openToDoctors({ ...choosingAll, slots: [slotA, slotB, slotD] })
    const requestsBefore = request.mock.calls.length

    filterButton('下午').click()
    await settle()
    expect(root.textContent).toContain('当前筛选条件下暂无号源')
    expect(root.textContent).toContain('当前筛选为“下午”')
    expect(root.textContent).toContain('本科室共有 3 个号源')
    expect(root.textContent).toContain('下午无号')
    expect(root.querySelector('.doctor')).toBeNull()
    expect(root.textContent).not.toContain('近期暂无可用号源')

    button('清除筛选').click()
    await settle()
    expect(filterButton('全部').getAttribute('aria-pressed')).toBe('true')
    expect(doctorNames()).toEqual(['模拟林沐', '模拟周清'])
    expect(request.mock.calls.length).toBe(requestsBefore)

    filterButton('下午').click()
    await settle()
    button('改选其他科室').click()
    await settle()
    expect(root.textContent).toContain('选择就诊科室')
    expect(root.querySelector('.recommended h2')?.textContent).toBe('内科')
    expect(request.mock.calls.length).toBe(requestsBefore)

    mounted?.unmount()
    mounted = null
    root.innerHTML = ''
    await openToDoctors({ ...choosingAll, slots: [] })

    expect(root.textContent).toContain('本科室近期暂无可用号源')
    expect(root.textContent).toContain('近期暂无可用号源')
    expect(root.textContent).toContain('本科无号')
    expect(root.querySelector('.doctor')).toBeNull()
    expect(root.querySelector('.dates')).toBeNull()
    expect(filterButton('上午').disabled).toBe(true)
    expect(button('刷新号源').disabled).toBe(false)
    expect(button('重新选科').disabled).toBe(false)
    expect(root.textContent).not.toContain('当前筛选条件下暂无号源')

    reply({ ...choosingAll, revision: 5, slots: [slotA, slotB, slotC] })
    button('再次刷新号源').click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/departments/select',
      data: { revision: 4, departmentId: internal.id },
    })
    expect(doctorNames()).toEqual(['模拟林沐', '模拟周清', '模拟陈安'])
    expect(root.textContent).not.toContain('本科室近期暂无可用号源')
  })

  it('切换科室后清除旧医生、旧日期与筛选，旧请求结果不污染新列表', async () => {
    await openToDoctors({ ...choosingAll, slots: [slotA, slotB, slotC, slotD] })
    filterButton('下午').click()
    await settle()
    expect(doctorNames()).toEqual(['模拟陈安'])

    button('重新选科').click()
    await settle()
    expect(root.textContent).toContain('选择就诊科室')
    reply({ ...choosingAll, revision: 6, department: surgery, slots: [slotF] })
    button('外科').click()
    await settle()

    expect(root.textContent).toContain('外科 · 选择医生')
    expect(doctorNames()).toEqual(['模拟吴岚'])
    expect(root.textContent).not.toContain('模拟陈安')
    expect(root.textContent).not.toContain('模拟林沐')
    expect(filterButton('全部').getAttribute('aria-pressed')).toBe('true')
    expect(dateTabs()).toHaveLength(1)
    expect(dateTabs()[0].textContent).toContain('08/25')
    expect(dateTabs()[0].getAttribute('aria-pressed')).toBe('true')
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)

    mounted?.unmount()
    mounted = null
    root.innerHTML = ''
    const liveState = ref<State>({ ...choosingAll, slots: [slotA, slotB, slotC] })
    mounted = createApp({
      render: () => h(DoctorSchedule, { state: liveState.value, locked: false }),
    })
    mounted.mount(root)
    await nextTick()
    filterButton('下午').click()
    await settle()
    expect(root.querySelectorAll('.doctor')).toHaveLength(1)

    // 同一实例内收到新科室状态，并混入旧科室号源时，旧结果与旧筛选都不得残留。
    liveState.value = {
      ...choosingAll,
      revision: 9,
      department: surgery,
      selected: null,
      slots: [slotA, slotF],
    }
    await settle()

    expect(root.textContent).toContain('外科 · 选择医生')
    expect(doctorNames()).toEqual(['模拟吴岚'])
    expect(root.textContent).not.toContain('模拟林沐')
    expect(filterButton('全部').getAttribute('aria-pressed')).toBe('true')
    expect(filterButton('下午').getAttribute('aria-pressed')).toBe('false')
    expect(dateTabs()).toHaveLength(1)
    expect(dateTabs()[0].textContent).toContain('08/25')
  })

  it('所选号源失效（409）后自动核对状态并按最新号源重选', async () => {
    await openToDoctors()
    request.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { code: 'SLOT_UNAVAILABLE', message: '号源不可用' } },
    })
    reply({ ...choosingAll, revision: 6, slots: [{ ...slotB, remaining: 0 }, slotA, slotC] })
    selectButtons()[1].click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({ url: '/api/v1/triage/state', method: 'get' })
    expect(root.textContent).toContain('会话或号源已更新')
    expect(root.textContent).toContain('内科 · 选择医生')
    const buttons = selectButtons()
    expect(doctorNames()).toEqual([slotA.doctorName, slotC.doctorName])
    expect(buttons).toHaveLength(2)
    expect(buttons.every(item => !item.disabled)).toBe(true)

    reply({
      ...choosingAll,
      revision: 7,
      phase: 'PENDING',
      selected: slotA,
      confirmationId: 'confirm-demo-slot-42',
    })
    buttons[0].click()
    await settle()

    expect(request.mock.calls.at(-1)?.[0]).toMatchObject({
      url: '/api/v1/triage/slots/select',
      data: { revision: 6, slotId: slotA.id },
    })
    expect(root.textContent).toContain('核对挂号信息')
    expect(root.textContent).toContain('模拟林沐')
    expect(request.mock.calls.filter(([cfg]) => cfg.url.endsWith('/confirm'))).toHaveLength(0)
  })

  it('筛选、日期与选择均为原生按钮；锁定时全部禁用且不发出事件', async () => {
    mounted = createApp({
      render: () => h(DoctorSchedule, { state: choosingAll, locked: false }),
    })
    mounted.mount(root)
    await nextTick()

    const filters = [...root.querySelectorAll('.filter-options button')] as HTMLButtonElement[]
    expect(filters.map(item => item.textContent?.trim())).toEqual(['全部', '上午', '下午'])
    for (const item of filters) {
      expect(item.type).toBe('button')
      item.focus()
      expect(document.activeElement).toBe(item)
    }
    expect(filters.map(item => item.getAttribute('aria-pressed'))).toEqual(['true', 'false', 'false'])
    filters[1].click()
    await settle()
    expect(filters[1].getAttribute('aria-pressed')).toBe('true')

    const tabs = dateTabs()
    expect(tabs).toHaveLength(2)
    tabs[1].click()
    await settle()
    expect(dateTabs()[1].getAttribute('aria-pressed')).toBe('true')
    const selects = selectButtons()
    expect(selects).toHaveLength(1)
    expect(selects[0].type).toBe('button')
    expect(selects[0].getAttribute('aria-label')).toContain('模拟林沐')
    expect(selects[0].getAttribute('aria-label')).toContain('2030-08-22')
    selects[0].focus()
    expect(document.activeElement).toBe(selects[0])

    mounted.unmount()
    mounted = null
    root.innerHTML = ''
    const onChoose = vi.fn()
    const onBack = vi.fn()
    const onRefresh = vi.fn()
    mounted = createApp({
      render: () => h(DoctorSchedule, { state: choosingAll, locked: true, onChoose, onBack, onRefresh }),
    })
    mounted.mount(root)
    await nextTick()

    expect(root.textContent).toContain('更新中')
    const lockedButtons = [...root.querySelectorAll('button')] as HTMLButtonElement[]
    expect(lockedButtons.length).toBeGreaterThan(0)
    expect(lockedButtons.every(item => item.disabled)).toBe(true)
    lockedButtons.forEach(item => item.click())
    expect(onChoose).not.toHaveBeenCalled()
    expect(onBack).not.toHaveBeenCalled()
    expect(onRefresh).not.toHaveBeenCalled()

    mounted.unmount()
    mounted = null
    root.innerHTML = ''
    mounted = createApp({
      render: () => h(DoctorSchedule, { state: choosingAll, locked: false, onChoose }),
    })
    mounted.mount(root)
    await nextTick()
    const actionable = selectButtons()
    actionable[0].click()
    actionable[0].click()
    await settle()
    expect(onChoose).toHaveBeenCalledTimes(1)
    expect(onChoose).toHaveBeenCalledWith(slotA.id)
  })
})
