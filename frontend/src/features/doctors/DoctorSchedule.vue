<!-- AI 辅助实现（基于 Codex 初稿完善）D4 的排班选择入口。按日期分组并支持午别筛选，保留接口返回顺序。 -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowLeft, Clock, Refresh, UserFilled, WarningFilled } from '@element-plus/icons-vue'
import type { Slot, State } from '../../api/triage'

type PeriodFilter = 'all' | 'am' | 'pm'
type Action = 'back' | 'refresh' | 'choose'

const props = defineProps<{ state: State; locked: boolean }>()
const emit = defineEmits<{ back: []; refresh: []; choose: [id: number] }>()

const filterOptions: { value: PeriodFilter; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'am', label: '上午' },
  { value: 'pm', label: '下午' },
]

function periodKind(period: string): 'am' | 'pm' | 'other' {
  if (period.includes('上午')) return 'am'
  if (period.includes('下午')) return 'pm'
  return 'other'
}

// Codex 补充：日期、午别、统计和空态共用同一份有余号的排班。
function isValidSlot(slot: Slot) {
  return Number.isSafeInteger(slot.id) && slot.id > 0
    && !!slot.doctorName && !!slot.period
    && Number.isFinite(slot.fee) && slot.fee >= 0
    && Number.isSafeInteger(slot.remaining) && slot.remaining > 0
    && slot.departmentId === props.state.department?.id
}

const slots = computed(() => props.state.slots.filter(isValidSlot))
const deptEmpty = computed(() => slots.value.length === 0)

const filter = ref<PeriodFilter>('all')
const filteredSlots = computed(() =>
  filter.value === 'all' ? slots.value : slots.value.filter(slot => periodKind(slot.period) === filter.value),
)
const filterEmpty = computed(() => !deptEmpty.value && filteredSlots.value.length === 0)
const filterLabel = computed(() => filterOptions.find(option => option.value === filter.value)?.label ?? '全部')

// 保留服务端返回的日期与班次顺序，不做二次排序。
const dates = computed(() => [...new Set(filteredSlots.value.map(slot => slot.date))])
const chosen = ref<string | undefined>(props.state.selected?.date)
const current = computed(() => chosen.value && dates.value.includes(chosen.value) ? chosen.value : dates.value[0])
const options = computed(() => filteredSlots.value.filter(slot => slot.date === current.value))
const weekday = new Intl.DateTimeFormat('zh-CN', { weekday: 'short', timeZone: 'Asia/Shanghai' })

const submitting = ref<Action | null>(null)
const busy = computed(() => props.locked || submitting.value !== null)
const disabled = computed(() => busy.value)

watch(() => props.locked, locked => {
  if (!locked) submitting.value = null
})
watch(() => props.state.revision, () => {
  submitting.value = null
})
// 切换科室后重置本地筛选和日期，避免旧科室的日期或午别筛选残留。
watch(() => props.state.department?.id, () => {
  filter.value = 'all'
  chosen.value = props.state.selected?.date
  submitting.value = null
})
watch([filter, dates], ([, nextDates]) => {
  if (!nextDates.length) return
  if (!chosen.value || !nextDates.includes(chosen.value)) chosen.value = nextDates[0]
})

// 失败响应可能在同一轮事件循环内结束，补一次异步检查避免本地点击锁滞留。
function releaseIfUnlocked() {
  globalThis.setTimeout(() => {
    if (!props.locked) submitting.value = null
  }, 0)
}

function setFilter(value: PeriodFilter) {
  if (disabled.value || value === filter.value) return
  filter.value = value
}

function setDate(date: string) {
  if (disabled.value) return
  chosen.value = date
}

function clearFilter() {
  setFilter('all')
}

function requestBack() {
  if (disabled.value) return
  submitting.value = 'back'
  emit('back')
  releaseIfUnlocked()
}

function requestRefresh() {
  if (disabled.value) return
  submitting.value = 'refresh'
  emit('refresh')
  releaseIfUnlocked()
}

function choose(id: number) {
  if (disabled.value) return
  const slot = slots.value.find(item => item.id === id)
  if (!slot || slot.remaining < 1) return
  submitting.value = 'choose'
  emit('choose', id)
  releaseIfUnlocked()
}

const statusBadge = computed(() => {
  if (busy.value) return { label: '更新中', kind: 'submitting' as const }
  if (deptEmpty.value) return { label: '本科无号', kind: 'sync' as const }
  if (filterEmpty.value) return { label: `${filterLabel.value}无号`, kind: 'sync' as const }
  if (filter.value !== 'all') return { label: `已筛选：${filterLabel.value}`, kind: 'pending' as const }
  return { label: '待选择号源', kind: 'pending' as const }
})
</script>
<template>
  <section class="selection doctor-schedule">
    <div class="schedule-nav">
      <div class="nav-links">
        <button type="button" class="link" :disabled="disabled" @click="requestBack"><ArrowLeft />重新选科</button>
        <button type="button" class="link" :disabled="disabled" @click="requestRefresh"><Refresh />刷新号源</button>
      </div>
      <span :class="['status-pill', `is-${statusBadge.kind}`]" role="status">{{ statusBadge.label }}</span>
    </div>
    <h1>{{ state.department?.name }} · 选择医生</h1>
    <p class="lead">{{ state.phase === 'CHOOSING' ? state.question : '请重新选择医生及出诊时段。' }}</p>
    <p class="legend-note">按服务端返回顺序展示当前科室的有效排班；停诊、过期与满号不可选。选择班次仅进入核对页，不会扣号或提交挂号。</p>

    <div class="period-filter">
      <span class="filter-label">出诊午别</span>
      <div class="filter-options" role="group" aria-label="出诊午别筛选">
        <button v-for="option in filterOptions" :key="option.value" type="button"
          :aria-pressed="filter === option.value" :disabled="disabled || deptEmpty"
          @click="setFilter(option.value)">{{ option.label }}</button>
      </div>
      <span class="filter-count" role="status" aria-live="polite">
        <template v-if="busy">正在更新号源…</template>
        <template v-else-if="deptEmpty">本科室无可用号源</template>
        <template v-else-if="filterEmpty">当前筛选无匹配号源</template>
        <template v-else>当前日期显示 {{ options.length }} 个号源 · 本科室共 {{ slots.length }} 个</template>
      </span>
    </div>

    <div v-if="busy" class="status-banner is-submitting" role="status" aria-live="polite">
      <Clock />
      <div>
        <strong>正在更新排班</strong>
        <p>正在向服务端获取当前科室最新号源或提交所选班次，请稍候，请勿重复点击；查询与刷新不会占用名额。</p>
      </div>
    </div>
    <div v-else-if="deptEmpty" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>本科室近期暂无可用号源</strong>
        <p>可点击“刷新号源”重新查询，或“重新选科”改选其他有效科室。刷新号源不会占用名额，也不会提交挂号。</p>
      </div>
    </div>
    <div v-else-if="filterEmpty" class="status-banner is-sync" role="status" aria-live="polite">
      <WarningFilled />
      <div>
        <strong>当前筛选条件下暂无号源</strong>
        <p>当前筛选为“{{ filterLabel }}”，本科室共有 {{ slots.length }} 个号源分布在其他时段。可清除筛选查看全部号源，也可刷新号源或改选其他科室。</p>
      </div>
    </div>

    <div v-if="deptEmpty" class="empty-panel" role="status">
      <p class="empty">近期暂无可用号源。请稍后刷新，或重新选择科室。</p>
      <div class="empty-actions">
        <button type="button" class="secondary" :disabled="disabled" @click="requestRefresh"><Refresh />再次刷新号源</button>
        <button type="button" class="secondary" :disabled="disabled" @click="requestBack"><ArrowLeft />改选其他科室</button>
      </div>
    </div>
    <div v-else-if="filterEmpty" class="empty-panel" role="status">
      <p class="empty">当前筛选（{{ filterLabel }}）条件下暂无号源。清除筛选可查看本科室全部 {{ slots.length }} 个号源。</p>
      <div class="empty-actions">
        <button type="button" class="primary" :disabled="disabled" @click="clearFilter">清除筛选</button>
        <button type="button" class="secondary" :disabled="disabled" @click="requestRefresh"><Refresh />再次刷新号源</button>
        <button type="button" class="secondary" :disabled="disabled" @click="requestBack"><ArrowLeft />改选其他科室</button>
      </div>
    </div>

    <div v-else class="schedule">
      <div class="dates" role="group" aria-label="出诊日期">
        <button v-for="date in dates" :key="date" type="button" :aria-pressed="current === date"
          :disabled="disabled" @click="setDate(date)">
          {{ date.slice(5).replace('-', '/') }}
          <span>{{ weekday.format(new Date(date + 'T12:00:00+08:00')) }}</span>
        </button>
      </div>
      <ul class="slot-list" aria-label="可预约排班列表">
        <li v-for="slot in options" :key="slot.id" class="doctor">
          <span class="portrait"><UserFilled /></span>
          <div class="person">
            <strong>{{ slot.doctorName }}</strong> <small>{{ slot.title }}</small>
            <p>擅长 {{ slot.specialty }}</p>
            <p class="slot-meta">出诊日期 {{ slot.date }}</p>
          </div>
          <div class="shift">
            <strong>{{ slot.period }}</strong>
            <p>¥{{ slot.fee.toFixed(2) }}<small class="quota">余 {{ slot.remaining }} 号</small></p>
          </div>
          <button type="button" class="secondary" :disabled="disabled || slot.remaining < 1"
            :aria-label="`选择${slot.doctorName}${slot.period}（${slot.date}）`" @click="choose(slot.id)">选择</button>
        </li>
      </ul>
    </div>
  </section>
</template>
<style scoped>
.schedule-nav {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.nav-links {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 18px;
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
.legend-note {
  margin-top: 10px;
  font-size: 13px;
  color: var(--muted);
}
.period-filter {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 14px;
  margin-top: 20px;
  padding: 12px 16px;
  border-radius: 14px;
  background: #fff;
  border: 1px solid var(--line);
  box-shadow: 0 3px 12px #3e689806;
}
.filter-label {
  font-size: 13px;
  color: #294669;
  font-weight: 600;
  white-space: nowrap;
}
.filter-options {
  display: inline-flex;
  gap: 6px;
  padding: 4px;
  border-radius: 12px;
  background: #eef4fd;
}
.filter-options button {
  min-height: 36px;
  padding: 0 14px;
  border-radius: 9px;
  font-size: 14px;
  color: var(--muted);
  font-weight: 550;
}
.filter-options button[aria-pressed="true"] {
  background: #fff;
  color: var(--blue);
  box-shadow: 0 2px 8px #1d69dc1a;
}
.filter-options button:not([aria-pressed="true"]):hover:not(:disabled) {
  color: var(--blue);
}
.filter-count {
  margin-left: auto;
  font-size: 13px;
  color: var(--muted);
}
.empty-panel {
  margin-top: 28px;
  padding: 34px 24px;
  border-radius: 20px;
  background: #fff;
  border: 1px solid var(--line);
  box-shadow: var(--shadow);
  text-align: center;
}
.empty-panel .empty {
  padding: 0;
}
.empty-actions {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 18px;
}
.empty-actions .primary,
.empty-actions .secondary {
  min-height: 40px;
  padding: 0 16px;
  font-size: 14px;
  border-radius: 10px;
}
.slot-meta {
  margin-top: 4px;
  font-size: 13px;
  color: #5b7191;
}
@media (max-width: 640px) {
  .schedule-nav {
    align-items: flex-start;
  }
  .period-filter {
    padding: 10px 12px;
    gap: 8px 10px;
  }
  .filter-options {
    width: 100%;
  }
  .filter-options button {
    flex: 1;
  }
  .filter-count {
    margin-left: 0;
    width: 100%;
  }
  .status-banner {
    padding: 12px 14px;
    font-size: 13px;
  }
  .status-banner p {
    font-size: 13px;
  }
  .empty-panel {
    padding: 24px 16px;
    border-radius: 16px;
  }
  .empty-actions {
    flex-direction: column;
  }
  .empty-actions button {
    width: 100%;
  }
}
</style>
