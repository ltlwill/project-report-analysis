<script setup lang="ts">
import { computed, h, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import {
  NAvatar,
  NButton,
  NDataTable,
  NDatePicker,
  NEmpty,
  NInput,
  NModal,
  NIcon,
  NPopconfirm,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSpin,
  NTag,
  useDialog,
  useMessage,
  type DataTableColumns,
  type DataTableSortState,
  type SelectOption,
} from 'naive-ui'
import dayjs from 'dayjs'
import copy from 'copy-to-clipboard'
import * as XLSX from 'xlsx'
import { useRouter } from 'vue-router'
import type { EChartsOption } from 'echarts'
import ChartPanel from '../components/ChartPanel.vue'
import DataAsOfBadge from '../components/DataAsOfBadge.vue'
import EChart from '../components/EChart.vue'
import KpiCard from '../components/KpiCard.vue'
import { analysisApi } from '../api/analysis'
import { authApi } from '../api/auth'
import { notifyApi } from '../api/notify'
import { systemApi } from '../api/system'
import { clearAuth, getStoredUser } from '../api/token'
import { useFilterStore } from '../stores/filters'
import type {
  NeverReporter,
  OverviewResponse,
  PersonDay,
  PersonRow,
  ProjectAnomaly,
  ProjectAnomalyPerson,
  ProjectSummary,
} from '../types/analysis'

type BackendState = 'checking' | 'ok' | 'db-missing' | 'down'
type Tone = 'default' | 'ok' | 'bad' | 'warn' | 'info' | 'violet'

interface KpiItem {
  label: string
  value: string
  foot: string
  tone: Tone
  footWrap?: boolean
}

interface MisfillRow {
  empNo: string
  name: string
  empType: string
  salType: string
  status: string
  attName: string
  hire: string | null
  leave: string | null
  extraDays: number
  nonRdDays: number
  diffDays: number
  diffHours: number
  lastDate: string | null
}

interface MisfillDay {
  date: string
  kind: '无需填报' | '非研发' | '工时不符'
  workType: string
  attendHours: number
  reportHours: number
  diff: number
}

const message = useMessage()
const dialog = useDialog()
const filters = useFilterStore()
const router = useRouter()
const currentUser = getStoredUser()
const avatarText = currentUser
  ? currentUser.name.trim().slice(0, 1) || currentUser.empNo.slice(0, 1).toUpperCase()
  : ''

async function onLogout() {
  try {
    await authApi.logout()
  } catch {
    // 退出接口失败时仍清理本地会话
  }
  clearAuth()
  await router.replace({ name: 'login' })
}

const empTypeOptions = [
  { label: '全部', value: 'all' },
  { label: 'IDL', value: 'IDL' },
  { label: 'DL', value: 'DL' },
]

const salTypeOptions = [
  { label: '全部', value: 'all' },
  { label: '月薪', value: '月薪' },
  { label: '时薪', value: '时薪' },
]

const statusOptions = [
  { label: '全部', value: 'all' },
  { label: '在职', value: '在职' },
  { label: '已离职', value: '已离职' },
]

const monthOptions = computed(() => [
  { label: '全部月份', value: 'all' },
  ...[...(overview.value?.meta.months ?? [])].reverse().map((month) => ({
    label: `${month.slice(0, 4)} 年 ${Number(month.slice(5, 7))} 月`,
    value: month,
  })),
])

const overview = ref<OverviewResponse | null>(null)
const loading = ref(false)
const backendState = ref<BackendState>('checking')
const notifyAllowed = ref(false)
const notifyLoading = ref<'missing' | 'misfill' | 'project' | null>(null)

async function loadNotifyPermission() {
  try {
    notifyAllowed.value = await authApi.notifyPermission()
  } catch {
    notifyAllowed.value = false
  }
}

function buildNotifyMessage(name: string, label: string, typeLabel: string, dates: string[]) {
  return (
    '工时填报异常通知：\n' +
    `${name}，您${label}工时填报存在异常情况，请及时检查处理!` +
    '<a href="https://499323j1m5.vicp.fun/project-mgr/#/timesheet">去处理</a>\n' +
    `${typeLabel}${dates.length}天：${dates.join(',')}`
  )
}

function notifyDates(empNo: string, type: 'missing' | 'misfill') {
  const data = overview.value
  if (!data) return []
  const dates = new Set<string>()
  if (type === 'missing') {
    for (const day of data.personDays) {
      if (day.empNo === empNo && day.reported === 0) dates.add(day.date)
    }
  } else {
    for (const day of data.extraDays) {
      if (day.empNo === empNo) dates.add(day.date)
    }
    for (const day of data.personDays) {
      if (
        day.empNo === empNo &&
        day.reported === 1 &&
        Math.abs(day.reportHours - day.hours) > 0.001
      ) {
        dates.add(day.date)
      }
    }
  }
  return [...dates].sort()
}

function onNotify(type: 'missing' | 'misfill' | 'project') {
  const data = overview.value
  const range = filters.range
  const start = range ? dayjs(range[0]).format('YYYY-MM-DD') : data?.meta.dateStart
  const end = range ? dayjs(range[1]).format('YYYY-MM-DD') : data?.meta.dateEnd
  if (!start || !end) {
    message.warning('日期范围尚未就绪，请稍后重试')
    return
  }
  const month = filters.month !== 'all' ? filters.month : null
  const label = month ? `${month}月` : `${start} 至 ${end}`
  const typeLabel = type === 'missing' ? '缺填' : type === 'misfill' ? '错填' : '项目异常'
  const messages = type === 'project'
    ? projectAnomalyRows.value.filter((row) => row.status === '在职').map((row) => {
      const dates = [...new Set(data?.projectAnomalies
        .filter((detail) => detail.empNo === row.empNo)
        .map((detail) => detail.reportDate))].sort()
      return {
        empNo: row.empNo,
        msg: buildNotifyMessage(row.name || row.empNo, label, '项目异常涉及', dates) +
          `\n项目不存在${row.missingProjects}次；项目日期不匹配${row.dateMismatchProjects}次`,
      }
    })
    : (type === 'missing'
      ? visiblePersons.value.filter((row) => row.missing > 0 && row.status === '在职')
      : misfillRows.value.filter((row) => row.status === '在职')
    ).flatMap((row) => {
      const dates = notifyDates(row.empNo, type)
      if (!dates.length) return []
      return [{ empNo: row.empNo, msg: buildNotifyMessage(row.name || row.empNo, label, typeLabel, dates) }]
    })
  if (!messages.length) {
    message.warning('当前筛选下没有需要发送通知的在职人员')
    return
  }
  dialog.warning({
    title: `发送${typeLabel}通知`,
    content: `将向 ${messages.length} 名在职人员发送企业微信通知，确认发送？`,
    positiveText: '发送',
    negativeText: '取消',
    onPositiveClick: async () => {
      notifyLoading.value = type
      try {
        const count = await notifyApi.send(messages)
        message.success(`已发送 ${count} 条通知`)
      } catch (error) {
        message.error(error instanceof Error ? error.message : '通知发送失败，请稍后重试')
      } finally {
        notifyLoading.value = null
      }
    },
  })
}

const busy = computed(() => loading.value || backendState.value === 'checking')

const backendBadge = computed<{
  type: 'default' | 'success' | 'warning' | 'error'
  text: string
}>(() => {
  if (loading.value) {
    return { type: 'default', text: '数据加载中…' }
  }
  switch (backendState.value) {
    case 'checking':
      return { type: 'default', text: '正在检查服务' }
    case 'ok':
      return { type: 'success', text: '服务已连接' }
    case 'db-missing':
      return { type: 'warning', text: '服务已连接 · 数据库待接入' }
    default:
      return { type: 'error', text: '服务连接失败' }
  }
})

const rangeText = computed(() => {
  const range = filters.range
  if (!range) return overview.value ? `${overview.value.meta.dateStart} ~ ${overview.value.meta.dateEnd}` : '全量'
  return `${dayjs(range[0]).format('YYYY-MM-DD')} ~ ${dayjs(range[1]).format('YYYY-MM-DD')}`
})

const lastDataDate = computed(() => {
  const data = overview.value
  if (!data) return null
  return data.dates.length ? data.dates[data.dates.length - 1] : data.meta.dateEnd
})

async function checkBackend() {
  backendState.value = 'checking'
  try {
    await systemApi.ping()
  } catch {
    backendState.value = 'down'
    return
  }
  try {
    const result = await systemApi.dbCheck()
    backendState.value = result.ok ? 'ok' : 'db-missing'
  } catch {
    backendState.value = 'db-missing'
  }
}

async function load(refresh = false) {
  loading.value = true
  void loadNotifyPermission()
  try {
    const range = filters.range
    const data = await analysisApi.overview({
      start: range ? dayjs(range[0]).format('YYYY-MM-DD') : undefined,
      end: range ? dayjs(range[1]).format('YYYY-MM-DD') : undefined,
      refresh,
    })
    overview.value = data
    backendState.value = 'ok'
    if (!range && data.meta.dateStart && data.meta.dateEnd) {
      filters.range = [dayjs(data.meta.dateStart).valueOf(), dayjs(data.meta.dateEnd).valueOf()]
    }
  } catch (error) {
    backendState.value = backendState.value === 'down' ? 'down' : 'db-missing'
    message.error(error instanceof Error ? error.message : '分析数据加载失败')
  } finally {
    loading.value = false
  }
}

async function onRefresh() {
  await checkBackend()
  if (backendState.value !== 'ok') {
    message.warning('服务或数据库未就绪，请稍后再试')
    return
  }
  await load(true)
  if (backendState.value === 'ok') message.success('数据已刷新')
}

function onRangeChange(value: number | [number, number] | null) {
  filters.range = Array.isArray(value) && value[0] != null && value[1] != null ? [value[0], value[1]] : null
  filters.month = monthOfRange(filters.range)
  if (backendState.value === 'ok') void load()
}

function monthOfRange(range: [number, number] | null) {
  if (!range) return 'all'
  const start = dayjs(range[0])
  const end = dayjs(range[1])
  if (start.date() === 1 && end.date() === start.daysInMonth() && start.isSame(end, 'month')) {
    return start.format('YYYY-MM')
  }
  return 'all'
}

function onMonthChange(value: string | number | Array<string | number> | null) {
  if (typeof value !== 'string') return
  filters.month = value
  if (value === 'all') {
    filters.range = null
  } else {
    const start = dayjs(`${value}-01`)
    filters.range = [start.valueOf(), start.endOf('month').valueOf()]
  }
  if (backendState.value === 'ok') void load()
}

function onEmpTypeChange(value: string | number | Array<string | number> | null) {
  if (value === 'all' || value === 'IDL' || value === 'DL') filters.empType = value
}

function onSalTypeChange(value: string | number | Array<string | number> | null) {
  if (value === 'all' || value === '月薪' || value === '时薪') filters.salType = value
}

function onStatusChange(value: string | number | Array<string | number> | null) {
  if (value === 'all' || value === '在职' || value === '已离职') {
    filters.status = value
  }
}

function onReset() {
  filters.reset()
  message.info('筛选条件已重置')
  if (backendState.value === 'ok') void load()
}

onMounted(async () => {
  void loadNotifyPermission()
  await checkBackend()
  if (backendState.value === 'ok') await load()
})

const sectionAnchors = [
  { id: 'sec-kpi', label: '概览' },
  { id: 'sec-trend', label: '趋势' },
  { id: 'sec-monthly', label: '月度' },
  { id: 'sec-weekday', label: '星期' },
  { id: 'sec-top', label: 'TOP15' },
  { id: 'sec-pareto', label: '集中度' },
  { id: 'sec-missing', label: '缺填明细' },
  { id: 'sec-misfill', label: '错填明细' },
  { id: 'sec-project-anomaly', label: '项目异常' },
  { id: 'sec-never', label: '从未填报' },
  { id: 'sec-project-summary', label: '项目汇总' },
]

const activeAnchor = ref(sectionAnchors[0].id)
const showBackTop = ref(false)
let scrollTick = 0

function updateScrollState() {
  showBackTop.value = window.scrollY > 600
  const threshold = 120
  let current = sectionAnchors[0].id
  for (const anchor of sectionAnchors) {
    const element = document.getElementById(anchor.id)
    if (element && element.getBoundingClientRect().top <= threshold) {
      current = anchor.id
    }
  }
  activeAnchor.value = current
}

function onWindowScroll() {
  if (scrollTick) return
  scrollTick = requestAnimationFrame(() => {
    scrollTick = 0
    updateScrollState()
  })
}

onMounted(() => {
  window.addEventListener('scroll', onWindowScroll, { passive: true })
  updateScrollState()
})

onBeforeUnmount(() => {
  window.removeEventListener('scroll', onWindowScroll)
  if (scrollTick) cancelAnimationFrame(scrollTick)
})

function jumpTo(id: string) {
  document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function backToTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

const keyword = computed(() => filters.q.trim().toLowerCase())

function matches(empNo: string, name: string) {
  if (!keyword.value) return true
  return empNo.toLowerCase().includes(keyword.value) || name.toLowerCase().includes(keyword.value)
}

const visiblePersons = computed<PersonRow[]>(() => {
  const data = overview.value
  if (!data) return []
  return data.persons
    .filter(
      (person) =>
        (filters.empType === 'all' || person.empType === filters.empType) &&
        (filters.salType === 'all' || person.salType === filters.salType) &&
        (filters.status === 'all' || person.status === filters.status) &&
        matches(person.empNo, person.name),
    )
    .map((person) => ({
      ...person,
      rate: person.expected ? (person.missing / person.expected) * 100 : 0,
    }))
})

const visibleEmpSet = computed(() => new Set(visiblePersons.value.map((person) => person.empNo)))

const visibleDays = computed<PersonDay[]>(() => {
  const data = overview.value
  if (!data) return []
  return data.personDays.filter((day) => visibleEmpSet.value.has(day.empNo))
})

const visibleNever = computed<NeverReporter[]>(() => {
  const data = overview.value
  if (!data) return []
  return data.neverReporter.filter(
    (person) =>
      (filters.empType === 'all' || person.empType === filters.empType) &&
      (filters.salType === 'all' || person.salType === filters.salType) &&
      (filters.status === 'all' || person.status === filters.status) &&
      matches(person.empNo, person.name),
  )
})

const misfillRows = computed<MisfillRow[]>(() => {
  const data = overview.value
  if (!data) return []
  const info = new Map<
    string,
    { name: string; empType: string; salType: string; status: string; attName: string; hire: string | null; leave: string | null }
  >()
  for (const person of data.persons) info.set(person.empNo, person)
  for (const person of data.neverReporter) {
    if (!info.has(person.empNo)) {
      info.set(person.empNo, {
        name: person.name,
        empType: person.empType,
        salType: person.salType,
        status: person.status,
        attName: person.name,
        hire: null,
        leave: null,
      })
    }
  }
  const rows = new Map<string, MisfillRow>()
  const ensure = (empNo: string, salType: string) => {
    let row = rows.get(empNo)
    if (!row) {
      const meta = info.get(empNo)
      row = {
        empNo,
        name: meta?.name ?? empNo,
        empType: meta?.empType ?? '-',
        salType: meta?.salType ?? salType,
        status: meta?.status ?? '-',
        attName: meta?.attName ?? '',
        hire: meta?.hire ?? null,
        leave: meta?.leave ?? null,
        extraDays: 0,
        nonRdDays: 0,
        diffDays: 0,
        diffHours: 0,
        lastDate: null,
      }
      rows.set(empNo, row)
    }
    return row
  }
  for (const day of data.extraDays) {
    if (!visibleEmpSet.value.has(day.empNo)) continue
    const row = ensure(day.empNo, day.salType)
    row.extraDays += 1
    if (day.kind === '非研发') row.nonRdDays += 1
    if (!row.lastDate || day.date > row.lastDate) row.lastDate = day.date
  }
  for (const day of data.personDays) {
    if (day.reported !== 1 || !visibleEmpSet.value.has(day.empNo)) continue
    const diff = day.reportHours - day.hours
    if (Math.abs(diff) <= 0.001) continue
    const row = ensure(day.empNo, day.salType)
    row.diffDays += 1
    row.diffHours += Math.abs(diff)
    if (!row.lastDate || day.date > row.lastDate) row.lastDate = day.date
  }
  return [...rows.values()].sort(
    (a, b) => b.extraDays + b.diffDays - (a.extraDays + a.diffDays),
  )
})

const misfillSummary = computed(() => {
  const rows = misfillRows.value
  return {
    persons: rows.length,
    extraDays: rows.reduce((sum, row) => sum + row.extraDays, 0),
    nonRdDays: rows.reduce((sum, row) => sum + row.nonRdDays, 0),
    diffDays: rows.reduce((sum, row) => sum + row.diffDays, 0),
    diffHours: Math.round(rows.reduce((sum, row) => sum + row.diffHours, 0) * 100) / 100,
  }
})

const projectAnomalyRows = computed<ProjectAnomalyPerson[]>(() => {
  const data = overview.value
  if (!data) return []
  return data.projectAnomalyPersons
    .filter(
      (person) =>
        (filters.empType === 'all' || person.empType === filters.empType) &&
        (filters.salType === 'all' || person.salType === filters.salType) &&
        (filters.status === 'all' || person.status === filters.status) &&
        matches(person.empNo, person.name),
    )
    .sort((a, b) => b.missingProjects + b.dateMismatchProjects - a.missingProjects - a.dateMismatchProjects)
})

const projectAnomalySummary = computed(() => {
  const rows = projectAnomalyRows.value
  const missing = rows.reduce((sum, row) => sum + row.missingProjects, 0)
  const dateMismatch = rows.reduce((sum, row) => sum + row.dateMismatchProjects, 0)
  return { persons: rows.length, missing, dateMismatch, total: missing + dateMismatch }
})

const projectSummaryFilter = ref<'all' | 'has' | 'none'>('all')
const projectSummaryBizLine = ref<string | null>('all')

const projectSummaryBizLineOptions = computed(() => {
  const values = new Set<string>()
  for (const row of overview.value?.projectSummaries ?? []) {
    if (row.productType?.trim()) values.add(row.productType)
  }
  return [
    { label: '全部业务线', value: 'all' },
    ...[...values].sort((a, b) => a.localeCompare(b, 'zh')).map((value) => ({ label: value, value })),
  ]
})

watch(projectSummaryBizLine, (value) => {
  if (!value) projectSummaryBizLine.value = 'all'
})

watch(projectSummaryBizLineOptions, (options) => {
  if (!options.some((option) => option.value === projectSummaryBizLine.value)) {
    projectSummaryBizLine.value = 'all'
  }
})

const renderBizLineLabel = (option: SelectOption) => {
  const label = typeof option.label === 'string' ? option.label : String(option.value)
  return h('span', { title: label }, label)
}

const projectSummaryRows = computed<ProjectSummary[]>(() => {
  const rows = overview.value?.projectSummaries ?? []
  const scoped =
    !projectSummaryBizLine.value || projectSummaryBizLine.value === 'all'
      ? rows
      : rows.filter((row) => row.productType === projectSummaryBizLine.value)
  if (projectSummaryFilter.value === 'has') return scoped.filter((row) => row.totalWorkHours > 0)
  if (projectSummaryFilter.value === 'none') return scoped.filter((row) => row.totalWorkHours <= 0)
  return scoped
})

const projectSummaryStats = computed(() => {
  const rows = projectSummaryRows.value
  const has = rows.filter((row) => row.totalWorkHours > 0).length
  return { total: rows.length, has, none: rows.length - has }
})

const missingFilter = ref<'all' | 'none' | 'missing'>('all')

const missingRows = computed<PersonRow[]>(() => {
  const rows = visiblePersons.value
  if (missingFilter.value === 'none') return rows.filter((row) => row.missing === 0)
  if (missingFilter.value === 'missing') return rows.filter((row) => row.missing > 0)
  return rows
})

const hasMissingPersons = computed(() =>
  visiblePersons.value.some((row) => row.missing > 0 && row.status === '在职'),
)

const hasMisfillPersons = computed(() => misfillRows.value.some((row) => row.status === '在职'))
const hasProjectAnomalyPersons = computed(() => projectAnomalyRows.value.some((row) => row.status === '在职'))

const missingSummary = computed(() => {
  const rows = missingRows.value
  const expected = rows.reduce((sum, row) => sum + row.expected, 0)
  const filled = rows.reduce((sum, row) => sum + row.filled, 0)
  const missing = rows.reduce((sum, row) => sum + row.missing, 0)
  return {
    persons: rows.length,
    expected,
    filled,
    missing,
    rate: expected ? (missing / expected) * 100 : 0,
  }
})

const formatter = new Intl.NumberFormat('zh-CN')

function fmt(value: number) {
  return formatter.format(value)
}

function pct(value: number | null) {
  return value == null || !Number.isFinite(value) ? '-' : `${value.toFixed(1)}%`
}

const kpis = computed<KpiItem[]>(() => {
  const data = overview.value
  if (!data) {
    const pending = busy.value ? '数据加载中…' : '数据暂不可用'
    return [
      { label: '统计人数', value: '-', foot: pending, tone: 'default' },
      { label: '应填报人日', value: '-', foot: pending, tone: 'default' },
      { label: '已填报人日', value: '-', foot: pending, tone: 'ok' },
      { label: '缺填人日', value: '-', foot: pending, tone: 'bad' },
      // { label: '存在缺填的人数', value: '-', foot: pending, tone: 'warn' },
      { label: '错填人日', value: '-', foot: pending, tone: 'default' },
      { label: '项目异常数', value: '-', foot: pending, tone: 'warn' },
    ]
  }
  const persons = visiblePersons.value
  // 只有非研发脏数据、应填报为 0 的人不参与人数类指标
  const activePersons = persons.filter((person) => person.expected > 0)
  const days = visibleDays.value
  const expected = days.length
  const filled = days.reduce((sum, day) => sum + (day.reported === 1 ? 1 : 0), 0)
  const missing = expected - filled
  const monthly = activePersons.filter((person) => person.salType === '月薪').length
  const hourly = activePersons.filter((person) => person.salType === '时薪').length
  const monthlyExpected = days.filter((day) => day.salType !== '时薪').length
  const hourlyExpected = days.filter((day) => day.salType === '时薪').length
  // const missingPersons = persons.filter((person) => person.missing > 0).length
  // const streak5 = persons.filter((person) => person.maxStreak >= 5).length
  const diffDays = days.filter(
    (day) => day.reported === 1 && Math.abs(day.reportHours - day.hours) > 0.001,
  )
  const extraDays = data.extraDays.filter((day) => visibleEmpSet.value.has(day.empNo))
  const nonRdExtra = extraDays.filter((day) => day.kind === '非研发').length
  const wrongDays = extraDays.length + diffDays.length
  const matched = filled - diffDays.length

  const dates = data.dates
  const last7 = dates.slice(Math.max(0, dates.length - 7))
  const last7Start = last7[0]
  const recent = last7Start ? days.filter((day) => day.date >= last7Start) : []
  const recentExpected = recent.length
  const recentMissing = recent.filter((day) => day.reported === 0).length
  const recentRate = pct(recentExpected ? (recentMissing / recentExpected) * 100 : null)

  return [
    {
      label: '统计人数',
      value: fmt(activePersons.length),
      foot: `月薪 ${monthly} · 时薪 ${hourly}`,
      tone: 'default',
    },
    {
      label: '应填报人日',
      value: fmt(expected),
      foot: `月薪 ${fmt(monthlyExpected)} · 时薪 ${fmt(hourlyExpected)}`,
      tone: 'info',
    },
    {
      label: '已填报人日',
      value: fmt(filled),
      foot: `覆盖率 ${pct(expected ? (filled / expected) * 100 : null)} · 工时一致 ${fmt(matched)}`,
      tone: 'ok',
    },
    {
      label: '缺填人日',
      value: fmt(missing),
      foot: `缺填率 ${pct(expected ? (missing / expected) * 100 : null)} · 近7天 ${recentRate}`,
      tone: 'bad',
    },
    // {
    //   label: '存在缺填的人数',
    //   value: fmt(missingPersons),
    //   foot: `连续缺填 ≥5 天：${streak5}`,
    //   tone: 'warn',
    // },
    {
      label: '错填人日',
      value: fmt(wrongDays),
      foot: `无需填报 ${fmt(extraDays.length - nonRdExtra)} 天 · 非研发 ${fmt(nonRdExtra)} 天 · 工时不符 ${fmt(diffDays.length)} 天`,
      tone: 'violet',
      footWrap: true,
    },
    {
      label: '项目异常数',
      value: fmt(projectAnomalySummary.value.total),
      foot: `不存在 ${fmt(projectAnomalySummary.value.missing)} · 日期不匹配 ${fmt(projectAnomalySummary.value.dateMismatch)}`,
      tone: 'warn',
      footWrap: true,
    },
  ]
})

const tooltipStyle = {
  backgroundColor: 'rgba(255,255,255,0.96)',
  borderColor: '#e6e9ef',
  textStyle: { color: '#1c2331', fontSize: 12 },
}

// 柱子宽度随分类数量自适应：分类越少越宽，避免 2 条与 20 条视觉宽度一致
function autoBarWidth(count: number, plotSize: number, min = 5, max = 64) {
  const slots = Math.max(1, count)
  return Math.max(min, Math.min(max, Math.round((plotSize / slots) * 0.55)))
}

const trendOption = computed<EChartsOption>(() => {
  const data = overview.value
  if (!data) return {}
  const dates = data.dates
  const expected = new Map<string, number>()
  const missing = new Map<string, number>()
  const anomaly = new Map<string, number>()
  for (const day of visibleDays.value) {
    expected.set(day.date, (expected.get(day.date) ?? 0) + 1)
    if (day.reported === 0) missing.set(day.date, (missing.get(day.date) ?? 0) + 1)
    if (day.mismatch === 1) anomaly.set(day.date, (anomaly.get(day.date) ?? 0) + 1)
  }
  const missSeries = dates.map((date) => missing.get(date) ?? 0)
  const anomalySeries = dates.map((date) => anomaly.get(date) ?? 0)
  const rateSeries = dates.map((date) => {
    const total = expected.get(date) ?? 0
    return total ? Number((((missing.get(date) ?? 0) / total) * 100).toFixed(1)) : null
  })
  const movingAverage = rateSeries.map((_, index) => {
    const window = rateSeries.slice(Math.max(0, index - 6), index + 1).filter((value) => value != null) as number[]
    return window.length ? Number((window.reduce((sum, value) => sum + value, 0) / window.length).toFixed(1)) : null
  })
  const start = dates.length > 120 ? Math.max(0, (1 - 120 / dates.length) * 100) : 0
  const barW = autoBarWidth(Math.min(dates.length, 120), 1150)

  return {
    tooltip: {
      trigger: 'axis',
      ...tooltipStyle,
      formatter: (params: unknown) => {
        const list = (Array.isArray(params) ? params : [params]) as { dataIndex?: number }[]
        const index = list[0]?.dataIndex
        if (index == null) return ''
        const date = dates[index]
        if (!date) return ''
        const total = expected.get(date) ?? 0
        const rate = rateSeries[index]
        const avg = movingAverage[index]
        return [
          `<b>${date} ${weekdayOf(date)}</b>`,
          `应填报 ${fmt(total)} 人日`,
          `缺填 ${fmt(missSeries[index] ?? 0)} 人日`,
          `工时异常 ${fmt(anomalySeries[index] ?? 0)} 人日`,
          `缺填率 ${rate == null ? '-' : `${rate}%`}（7 日移动平均 ${avg == null ? '-' : `${avg}%`}）`,
        ].join('<br/>')
      },
    },
    legend: { top: 0, itemWidth: 12, itemHeight: 8, textStyle: { fontSize: 11 } },
    grid: { left: 44, right: 48, top: 34, bottom: dates.length > 120 ? 52 : 30 },
    xAxis: {
      type: 'category',
      data: dates.map((date) => date.slice(5)),
      axisLabel: { fontSize: 10, interval: Math.max(0, Math.floor(dates.length / 12)) },
      axisTick: { show: false },
    },
    yAxis: [
      { type: 'value', name: '人日', nameTextStyle: { fontSize: 11 }, splitLine: { lineStyle: { color: '#eef1f6' } } },
      { type: 'value', name: '%', max: 100, nameTextStyle: { fontSize: 11 }, splitLine: { show: false } },
    ],
    dataZoom:
      dates.length > 120
        ? [
            { type: 'inside', start, end: 100 },
            { type: 'slider', start, end: 100, height: 14, bottom: 4 },
          ]
        : undefined,
    series: [
      {
        name: '缺填人日',
        type: 'bar',
        stack: 'problem',
        data: missSeries,
        itemStyle: { color: '#f0a6a9' },
        barMaxWidth: barW,
      },
      {
        name: '工时异常',
        type: 'bar',
        stack: 'problem',
        data: anomalySeries,
        itemStyle: { color: '#e08a00' },
        barMaxWidth: barW,
      },
      {
        name: '缺填率',
        type: 'line',
        yAxisIndex: 1,
        data: rateSeries,
        symbol: 'none',
        connectNulls: true,
        lineStyle: { width: 1.5, color: '#e5484d' },
        itemStyle: { color: '#e5484d' },
      },
      {
        name: '7 日移动平均',
        type: 'line',
        yAxisIndex: 1,
        data: movingAverage,
        symbol: 'none',
        connectNulls: true,
        lineStyle: { width: 1.5, color: '#2f6feb' },
        itemStyle: { color: '#2f6feb' },
      },
    ],
  } as EChartsOption
})

const monthlyOption = computed<EChartsOption>(() => {
  const map = new Map<string, { expected: number; filled: number; mismatch: number }>()
  for (const day of visibleDays.value) {
    const month = day.date.slice(0, 7)
    const item = map.get(month) ?? { expected: 0, filled: 0, mismatch: 0 }
    item.expected++
    if (day.reported === 1) item.filled++
    if (day.mismatch === 1) item.mismatch++
    map.set(month, item)
  }
  const months = [...map.keys()].sort()
  const normal = months.map((month) => map.get(month)!.filled - map.get(month)!.mismatch)
  const anomaly = months.map((month) => map.get(month)!.mismatch)
  const missing = months.map((month) => map.get(month)!.expected - map.get(month)!.filled)
  const rates = months.map((month, index) => {
    const item = map.get(month)!
    return item.expected ? Number(((missing[index] / item.expected) * 100).toFixed(1)) : 0
  })
  const barW = autoBarWidth(months.length, 520, 6)
  return {
    tooltip: {
      trigger: 'axis',
      ...tooltipStyle,
      formatter: (params: unknown) => {
        const list = (Array.isArray(params) ? params : [params]) as { dataIndex?: number }[]
        const index = list[0]?.dataIndex
        if (index == null) return ''
        const month = months[index]
        const item = month ? map.get(month) : undefined
        if (!month || !item) return ''
        return [
          `<b>${month}</b>`,
          `应填报 ${fmt(item.expected)} 人日`,
          `已填报 ${fmt(item.filled)} 人日`,
          `缺填 ${fmt(item.expected - item.filled)} 人日`,
          `工时异常 ${fmt(item.mismatch)} 人日`,
          `缺填率 ${rates[index].toFixed(1)}%`,
        ].join('<br/>')
      },
    },
    legend: { top: 0, itemWidth: 12, itemHeight: 8, textStyle: { fontSize: 11 } },
    grid: { left: 40, right: 44, top: 34, bottom: 34 },
    xAxis: {
      type: 'category',
      data: months,
      axisLabel: { fontSize: 10, interval: months.length > 18 ? 2 : 0 },
      axisTick: { show: false },
    },
    yAxis: [
      { type: 'value', name: '人日', nameTextStyle: { fontSize: 11 }, splitLine: { lineStyle: { color: '#eef1f6' } } },
      { type: 'value', name: '%', max: 100, nameTextStyle: { fontSize: 11 }, splitLine: { show: false } },
    ],
    series: [
      { name: '正常填报', type: 'bar', stack: 'total', data: normal, itemStyle: { color: '#0f9d76' }, barMaxWidth: barW },
      { name: '工时异常', type: 'bar', stack: 'total', data: anomaly, itemStyle: { color: '#e08a00' }, barMaxWidth: barW },
      { name: '缺填', type: 'bar', stack: 'total', data: missing, itemStyle: { color: '#f0a6a9' }, barMaxWidth: barW },
      {
        name: '缺填率',
        type: 'line',
        yAxisIndex: 1,
        data: rates,
        symbol: 'circle',
        symbolSize: 5,
        lineStyle: { width: 1.5, color: '#e5484d' },
        itemStyle: { color: '#e5484d' },
      },
    ],
  } as EChartsOption
})

const weekdayOption = computed<EChartsOption>(() => {
  const names = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
  const expected = new Array(7).fill(0)
  const missing = new Array(7).fill(0)
  for (const day of visibleDays.value) {
    const index = (dayjs(day.date).day() + 6) % 7
    expected[index]++
    if (day.reported === 0) missing[index]++
  }
  const rates = expected.map((total, index) => (total ? Number(((missing[index] / total) * 100).toFixed(1)) : 0))
  const barW = autoBarWidth(names.length, 520, 6)
  return {
    tooltip: {
      trigger: 'axis',
      ...tooltipStyle,
      formatter: (params: any) => {
        const index = params[0]?.dataIndex ?? 0
        return `${names[index]}<br/>应填 ${expected[index]} 人日<br/>缺填 ${missing[index]} 人日<br/>缺填率 ${rates[index]}%`
      },
    },
    grid: { left: 40, right: 20, top: 20, bottom: 28 },
    xAxis: { type: 'category', data: names, axisTick: { show: false }, axisLabel: { fontSize: 11 } },
    yAxis: {
      type: 'value',
      name: '%',
      max: 100,
      nameTextStyle: { fontSize: 11 },
      splitLine: { lineStyle: { color: '#eef1f6' } },
    },
    series: [
      { name: '缺填率', type: 'bar', data: rates, itemStyle: { color: '#e08a00', borderRadius: [4, 4, 0, 0] }, barMaxWidth: barW },
    ],
  } as EChartsOption
})

const topOption = computed<EChartsOption>(() => {
  const persons = visiblePersons.value
    .filter((person) => person.missing > 0)
    .slice(0, 15)
  const names = persons.map((person) => `${person.name} · ${person.empNo}`)
  const missing = persons.map((person) => person.missing)
  const rates = persons.map((person) => Number(person.rate.toFixed(1)))
  const barW = autoBarWidth(persons.length, 240, 8, 32)
  return {
    tooltip: { trigger: 'axis', ...tooltipStyle },
    grid: { left: 132, right: 110, top: 12, bottom: 24 },
    xAxis: {
      type: 'value',
      name: '缺填人日',
      nameTextStyle: { fontSize: 11 },
      splitLine: { lineStyle: { color: '#eef1f6' } },
    },
    yAxis: {
      type: 'category',
      data: names,
      inverse: true,
      axisLabel: { fontSize: 11, width: 126, overflow: 'truncate' },
      axisTick: { show: false },
    },
    series: [
      {
        name: '缺填人日',
        type: 'bar',
        data: missing,
        itemStyle: { color: '#e5484d' },
        barMaxWidth: barW,
        label: {
          show: true,
          position: 'right',
          distance: 8,
          fontSize: 11,
          color: '#7c8798',
          formatter: (params: { dataIndex: number }) =>
            `${missing[params.dataIndex]} 天 · ${rates[params.dataIndex].toFixed(1)}%`,
        },
      },
    ],
  } as EChartsOption
})

const paretoOption = computed<EChartsOption>(() => {
  const persons = visiblePersons.value
    .filter((person) => person.missing > 0)
    .slice()
    .sort((a, b) => b.missing - a.missing)
  const total = persons.reduce((sum, person) => sum + person.missing, 0)
  let running = 0
  const cumulative = persons.map((person) => {
    running += person.missing
    return total ? Number(((running / total) * 100).toFixed(1)) : 0
  })
  const names = persons.map((person) => person.empNo)
  const barW = autoBarWidth(persons.length, 480, 5, 48)
  return {
    tooltip: {
      trigger: 'axis',
      ...tooltipStyle,
      formatter: (params: unknown) => {
        const list = (Array.isArray(params) ? params : [params]) as { axisValue?: string }[]
        const empNo = list[0]?.axisValue
        const index = persons.findIndex((person) => person.empNo === empNo)
        if (index < 0) return ''
        const person = persons[index]
        return [
          `<b>${person.name} · ${person.empNo}</b>`,
          `${person.empType || '-'} · ${person.salType} · ${person.status}`,
          `应填报 ${person.expected} 天 · 已填报 ${person.filled} 天`,
          `缺填 ${person.missing} 天 · 缺填率 ${person.rate.toFixed(1)}%`,
          `累计缺填占比 ${cumulative[index]}%`,
        ].join('<br/>')
      },
    },
    legend: { top: 0, itemWidth: 12, itemHeight: 8, textStyle: { fontSize: 11 } },
    grid: { left: 40, right: 44, top: 34, bottom: 28 },
    xAxis: {
      type: 'category',
      data: names,
      axisLabel: { fontSize: 10, interval: Math.max(0, Math.floor(names.length / 12)) },
      axisTick: { show: false },
    },
    yAxis: [
      { type: 'value', name: '缺填人日', nameTextStyle: { fontSize: 11 }, splitLine: { lineStyle: { color: '#eef1f6' } } },
      { type: 'value', name: '%', max: 100, nameTextStyle: { fontSize: 11 }, splitLine: { show: false } },
    ],
    series: [
      {
        name: '缺填人日',
        type: 'bar',
        data: persons.map((person) => person.missing),
        itemStyle: { color: '#f0a6a9' },
        barMaxWidth: barW,
      },
      {
        name: '累计占比',
        type: 'line',
        yAxisIndex: 1,
        data: cumulative,
        symbol: 'circle',
        symbolSize: 5,
        lineStyle: { width: 1.5, color: '#e08a00' },
        itemStyle: { color: '#e08a00' },
      },
    ],
  } as EChartsOption
})

const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
function weekdayOf(date: string) {
  return WEEKDAYS[new Date(`${date}T00:00:00Z`).getUTCDay()]
}

function tagCell(text: string, tone = '') {
  return h('span', { class: ['wh-tag', tone] }, text || '-')
}

function typeTag(empType: string) {
  return tagCell(empType, empType === 'IDL' ? 'idl' : empType === 'DL' ? 'dl' : '')
}

function salTag(salType: string) {
  return tagCell(salType, salType === '时薪' ? 'hourly' : 'monthly')
}

function statusTag(status: string) {
  return tagCell(status, status === '已离职' ? 'left' : status === '在职' ? 'active' : 'unmatched')
}

function rateCell(rate: number) {
  const tone = rate >= 20 ? 'bad' : rate >= 5 ? 'warn' : 'ok'
  return h('div', { class: 'wh-rate-cell' }, [
    h('span', { class: 'wh-rate-text' }, `${rate.toFixed(1)}%`),
    h('div', { class: 'wh-rate-bar' }, [
      h('i', { class: tone, style: { width: `${Math.min(100, rate).toFixed(1)}%` } }),
    ]),
  ])
}

async function copyValue(text: string) {
  const ok = await copy(text)
  if (ok) message.success(`已复制：${text}`)
  else message.error('复制失败，请手动选择复制')
}

function copyCell(text: string) {
  return h('span', { class: 'wh-copy-cell' }, [
    h('span', text),
    h(
      'button',
      {
        class: 'wh-copy-btn',
        type: 'button',
        title: '复制',
        onClick: (event: MouseEvent) => {
          event.stopPropagation()
          void copyValue(text)
        },
      },
      [
        h(
          'svg',
          {
            viewBox: '0 0 24 24',
            fill: 'none',
            stroke: 'currentColor',
            'stroke-width': 2,
            'stroke-linecap': 'round',
            'stroke-linejoin': 'round',
          },
          [
            h('rect', { x: 9, y: 9, width: 11, height: 11, rx: 2 }),
            h('path', { d: 'M5 15h-1a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1' }),
          ],
        ),
      ],
    ),
  ])
}

const columns: DataTableColumns<PersonRow> = [
  { title: '工号', key: 'empNo', width: 110, fixed: 'left', render: (row) => copyCell(row.empNo) },
  { title: '姓名', key: 'name', width: 105, render: (row) => copyCell(row.name) },
  { title: '类型', key: 'empType', width: 80, render: (row) => typeTag(row.empType) },
  { title: '薪资', key: 'salType', width: 80, render: (row) => salTag(row.salType) },
  { title: '状态', key: 'status', width: 90, render: (row) => statusTag(row.status) },
  { title: '应填报', key: 'expected', width: 90, align: 'right', sorter: (a, b) => a.expected - b.expected },
  {
    title: '已填报',
    key: 'filled',
    width: 90,
    align: 'right',
    sorter: (a, b) => a.filled - b.filled,
    render: (row) => h('span', { class: row.filled ? 'wh-num-ok' : 'wh-num-dim' }, row.filled),
  },
  {
    title: '缺填',
    key: 'missing',
    width: 80,
    align: 'right',
    sorter: (a, b) => a.missing - b.missing,
    render: (row) => h('span', { class: row.missing ? 'wh-num-bad' : 'wh-num-dim' }, row.missing),
  },
  {
    title: '缺填率',
    key: 'rate',
    width: 140,
    align: 'right',
    sorter: (a, b) => a.rate - b.rate,
    render: (row) => rateCell(row.rate),
  },
  {
    title: '最长连续缺填',
    key: 'maxStreak',
    width: 120,
    align: 'right',
    sorter: (a, b) => a.maxStreak - b.maxStreak,
    render: (row) =>
      h('span', { class: row.maxStreak ? 'wh-num-bad' : 'wh-num-dim' }, row.maxStreak),
  },
  { title: '最近缺填日', key: 'lastMiss', width: 120 },
]

const neverColumns: DataTableColumns<NeverReporter> = [
  { title: '工号', key: 'empNo', width: 110, render: (row) => copyCell(row.empNo) },
  { title: '姓名', key: 'name', width: 110, render: (row) => copyCell(row.name) },
  { title: '类型', key: 'empType', width: 90, render: (row) => typeTag(row.empType) },
  { title: '薪资', key: 'salType', width: 90, render: (row) => salTag(row.salType) },
  { title: '状态', key: 'status', width: 100, render: (row) => statusTag(row.status) },
  { title: '生效入职', key: 'hire', width: 110, render: (row) => row.hire ?? '-' },
  {
    title: '离职日期',
    key: 'leave',
    width: 110,
    render: (row) => (row.leave ? row.leave : h('span', { class: 'wh-num-dim' }, '-')),
  },
  {
    title: '应填报人日',
    key: 'expected',
    width: 110,
    align: 'right',
    render: (row) => h('span', { class: 'wh-num-bad' }, row.expected),
  },
]

const drillRows = ref<PersonRow | null>(null)
const drillOpen = ref(false)

function openDrill(row: PersonRow) {
  drillRows.value = row
  drillOpen.value = true
}

const drillTitle = computed(() =>
  drillRows.value ? `${drillRows.value.name} · ${drillRows.value.empNo} 逐日缺填记录` : '逐日缺填记录',
)

const drillDays = computed<PersonDay[]>(() => {
  const data = overview.value
  const person = drillRows.value
  if (!data || !person) return []
  return data.personDays
    .filter((day) => day.empNo === person.empNo && day.reported === 0)
    .sort((a, b) => (a.date < b.date ? 1 : -1))
})

const drillMeta = computed(() => {
  const person = drillRows.value
  const data = overview.value
  if (!person || !data) return null
  const days = data.personDays.filter((day) => day.empNo === person.empNo)
  let missHours = 0
  const byMonth = new Map<string, number>()
  for (const day of days) {
    if (day.reported === 0) {
      missHours += day.hours
      const month = day.date.slice(0, 7)
      byMonth.set(month, (byMonth.get(month) ?? 0) + 1)
    }
  }
  const monthText = [...byMonth.entries()]
    .sort((a, b) => (a[0] < b[0] ? -1 : 1))
    .map(([month, count]) => `${month} ${count}天`)
    .join(' · ')
  return { missHours: Math.round(missHours * 10) / 10, monthText: monthText || '-' }
})

const drillColumns: DataTableColumns<PersonDay> = [
  { title: '日期', key: 'date', width: 110 },
  { title: '星期', key: 'weekday', width: 60, render: (row) => weekdayOf(row.date) },
  { title: '工作类型', key: 'workType', width: 140 },
  {
    title: '应填工时',
    key: 'hours',
    width: 100,
    align: 'right',
  },
  {
    title: '填报工时',
    key: 'reportHours',
    width: 100,
    align: 'right',
    render: () => h('span', { class: 'wh-num-dim' }, '-'),
  },
  { title: '薪资类型', key: 'salType', width: 100, render: (row) => salTag(row.salType) },
  { title: '状态', key: 'status', width: 100, render: () => tagCell('缺填', 'bad') },
]

const misfillColumns: DataTableColumns<MisfillRow> = [
  { title: '工号', key: 'empNo', width: 110, fixed: 'left', render: (row) => copyCell(row.empNo) },
  { title: '姓名', key: 'name', width: 105, render: (row) => copyCell(row.name) },
  { title: '类型', key: 'empType', width: 80, render: (row) => typeTag(row.empType) },
  { title: '薪资', key: 'salType', width: 80, render: (row) => salTag(row.salType) },
  { title: '状态', key: 'status', width: 90, render: (row) => statusTag(row.status) },
  {
    title: '无需填报/非研发天数',
    key: 'extraDays',
    width: 150,
    align: 'right',
    sorter: (a, b) => a.extraDays - b.extraDays,
    render: (row) =>
      h('span', { class: row.extraDays ? 'wh-num-bad' : 'wh-num-dim' }, row.extraDays),
  },
  {
    title: '工时不符天数',
    key: 'diffDays',
    width: 130,
    align: 'right',
    sorter: (a, b) => a.diffDays - b.diffDays,
    render: (row) =>
      h('span', { class: row.diffDays ? 'wh-num-warn' : 'wh-num-dim' }, row.diffDays),
  },
  {
    title: '工时差额(小时)',
    key: 'diffHours',
    width: 130,
    align: 'right',
    sorter: (a, b) => a.diffHours - b.diffHours,
    render: (row) =>
      h('span', { class: row.diffHours ? 'wh-num-violet' : 'wh-num-dim' }, row.diffHours),
  },
  { title: '最近错填日', key: 'lastDate', width: 120, render: (row) => row.lastDate ?? '-' },
]

const misfillActive = ref<MisfillRow | null>(null)
const misfillOpen = ref(false)

function openMisfill(row: MisfillRow) {
  misfillActive.value = row
  misfillOpen.value = true
}

const misfillTitle = computed(() =>
  misfillActive.value ? `${misfillActive.value.name} · ${misfillActive.value.empNo} 错填记录` : '错填记录',
)

const misfillDays = computed<MisfillDay[]>(() => {
  const data = overview.value
  const row = misfillActive.value
  if (!data || !row) return []
  const list: MisfillDay[] = []
  for (const day of data.extraDays) {
    if (day.empNo !== row.empNo) continue
    list.push({
      date: day.date,
      kind: day.kind ?? '无需填报',
      workType: day.workType,
      attendHours: day.hours,
      reportHours: day.reportHours,
      diff: day.hours > 0 ? day.reportHours - day.hours : 0,
    })
  }
  for (const day of data.personDays) {
    if (day.empNo !== row.empNo || day.reported !== 1) continue
    const diff = day.reportHours - day.hours
    if (Math.abs(diff) <= 0.001) continue
    list.push({
      date: day.date,
      kind: '工时不符',
      workType: day.workType,
      attendHours: day.hours,
      reportHours: day.reportHours,
      diff,
    })
  }
  return list.sort((a, b) => (a.date < b.date ? 1 : -1))
})

const misfillDayColumns: DataTableColumns<MisfillDay> = [
  { title: '日期', key: 'date', width: 110 },
  { title: '星期', key: 'weekday', width: 60, render: (row) => weekdayOf(row.date) },
  {
    title: '错填类型',
    key: 'kind',
    width: 100,
    render: (row) =>
      tagCell(
        row.kind,
        row.kind === '无需填报' ? 'bad' : row.kind === '非研发' ? 'violet' : 'warn',
      ),
  },
  { title: '工作类型', key: 'workType', width: 110 },
  {
    title: '考勤工时',
    key: 'attendHours',
    width: 90,
    align: 'right',
    render: (row) =>
      h(
        'span',
        { class: row.kind === '工时不符' ? 'wh-hours-ok' : undefined },
        row.attendHours,
      ),
  },
  {
    title: '填报工时',
    key: 'reportHours',
    width: 90,
    align: 'right',
    render: (row) => h('span', { class: 'wh-hours-bad' }, row.reportHours),
  },
  {
    title: '差额',
    key: 'diff',
    width: 80,
    align: 'right',
    render: (row) =>
      row.kind === '工时不符'
        ? h('span', { class: 'wh-num-violet' }, row.diff > 0 ? `+${row.diff}` : row.diff)
        : h('span', { class: 'wh-num-dim' }, '-'),
  },
]

const projectAnomalyColumns: DataTableColumns<ProjectAnomalyPerson> = [
  { title: '工号', key: 'empNo', width: 110, render: (row) => copyCell(row.empNo) },
  { title: '姓名', key: 'name', width: 130, render: (row) => copyCell(row.name) },
  { title: '类型', key: 'empType', width: 80, render: (row) => typeTag(row.empType) },
  { title: '薪资', key: 'salType', width: 80, render: (row) => salTag(row.salType) },
  { title: '状态', key: 'status', width: 90, render: (row) => statusTag(row.status) },
  {
    title: '项目不存在数',
    key: 'missingProjects',
    width: 150,
    align: 'right',
    sorter: (a, b) => a.missingProjects - b.missingProjects,
    render: (row) => h('span', { class: row.missingProjects ? 'wh-num-bad' : 'wh-num-dim' }, row.missingProjects),
  },
  {
    title: '项目日期不匹配数',
    key: 'dateMismatchProjects',
    width: 180,
    align: 'right',
    sorter: (a, b) => a.dateMismatchProjects - b.dateMismatchProjects,
    render: (row) => h('span', { class: row.dateMismatchProjects ? 'wh-num-warn' : 'wh-num-dim' }, row.dateMismatchProjects),
  },
]

const projectAnomalyEmpNo = ref<string | null>(null)
const projectAnomalyOpen = ref(false)
const projectAnomalyActive = computed(() =>
  overview.value?.projectAnomalyPersons.find((person) => person.empNo === projectAnomalyEmpNo.value),
)

function openProjectAnomaly(row: ProjectAnomalyPerson) {
  projectAnomalyEmpNo.value = row.empNo
  projectAnomalyOpen.value = true
}

function projectAnomalyRowProps(row: ProjectAnomalyPerson) {
  return {
    style: 'cursor: pointer',
    tabindex: 0,
    'aria-label': `查看${row.name || row.empNo}的项目异常明细`,
    onClick: () => openProjectAnomaly(row),
    onKeydown: (event: KeyboardEvent) => {
      if (event.target === event.currentTarget && (event.key === 'Enter' || event.key === ' ')) {
        event.preventDefault()
        openProjectAnomaly(row)
      }
    },
  }
}

const projectAnomalyTitle = computed(() => {
  const person = projectAnomalyActive.value
  return person ? `${person.name} · ${person.empNo} 项目异常记录` : '项目异常记录'
})

const projectAnomalyDetails = computed(() =>
  overview.value?.projectAnomalies
    .filter((row) => row.empNo === projectAnomalyEmpNo.value)
    .sort((a, b) => b.reportDate.localeCompare(a.reportDate) || a.reportId.localeCompare(b.reportId) || (a.projectCode ?? '').localeCompare(b.projectCode ?? '')) ?? [],
)

const projectAnomalyDetailColumns: DataTableColumns<ProjectAnomaly> = [
  { title: '报告日期', key: 'reportDate', width: '15%' },
  { title: '项目编码', key: 'projectCode', width: '18%', render: (row) => row.projectCode?.trim() ? copyCell(row.projectCode) : '-' },
  { title: '项目名称', key: 'projectName', width: '23%', render: (row) => row.projectName?.trim() ? copyCell(row.projectName) : '-' },
  { title: '项目开始日期', key: 'startDate', width: '14%', render: (row) => row.startDate || '-' },
  {
    title: '项目结束日期', key: 'endDate', width: '14%',
    render: (row) => row.kind === '项目不存在' ? '-' : row.endDate || '未结束',
  },
  {
    title: '异常原因', key: 'reason', width: '16%',
    render: (row) => tagCell(row.reason, row.kind === '项目不存在' ? 'bad' : 'warn'),
  },
]

const projectSummaryColumns: DataTableColumns<ProjectSummary> = [
  {
    title: '项目编号',
    key: 'projectCode',
    width: 150,
    render: (row) => (row.projectCode?.trim() ? copyCell(row.projectCode) : '-'),
  },
  {
    title: '项目名称',
    key: 'projectName',
    width: 280,
    ellipsis: { tooltip: true },
    render: (row) => (row.projectName?.trim() ? copyCell(row.projectName) : '-'),
  },
  {
    title: '业务线',
    key: 'productType',
    width: 130,
    ellipsis: { tooltip: true },
    render: (row) => row.productType || h('span', { class: 'wh-num-dim' }, '-'),
  },
  {
    title: '开始日期',
    key: 'startDate',
    width: 120,
    sorter: (a, b) => (a.startDate ?? '').localeCompare(b.startDate ?? ''),
  },
  {
    title: '结束日期',
    key: 'endDate',
    width: 120,
    sorter: (a, b) => (a.endDate ?? '').localeCompare(b.endDate ?? ''),
    render: (row) =>
      row.endDate || h(NTag, { size: 'small', type: 'info', bordered: false }, { default: () => '未结束' }),
  },
  {
    title: '工时汇总',
    key: 'totalWorkHours',
    width: 120,
    align: 'right',
    defaultSortOrder: 'descend',
    sorter: (a, b) => a.totalWorkHours - b.totalWorkHours,
    render: (row) =>
      h(
        'span',
        { class: row.totalWorkHours > 0 ? 'wh-num-ok' : 'wh-num-dim' },
        row.totalWorkHours.toFixed(1),
      ),
  },
  {
    title: '填报次数',
    key: 'times',
    width: 110,
    align: 'right',
    sorter: (a, b) => a.times - b.times,
    render: (row) => h('span', { class: row.times > 0 ? undefined : 'wh-num-dim' }, fmt(row.times)),
  },
]

function exportConditionText() {
  const parts = [
    `日期 ${rangeText.value}`,
    `月份 ${filters.month === 'all' ? '全部' : filters.month}`,
    `员工类型 ${filters.empType === 'all' ? '全部' : filters.empType}`,
    `薪资类型 ${filters.salType === 'all' ? '全部' : filters.salType}`,
    `在职状态 ${filters.status === 'all' ? '全部' : filters.status}`,
  ]
  if (filters.q.trim()) parts.push(`搜索「${filters.q.trim()}」`)
  parts.push(`导出时间 ${dayjs().format('YYYY-MM-DD HH:mm')}`)
  return `查询条件：${parts.join(' · ')}`
}

interface ExportSheet {
  name: string
  header: string[]
  rows: (string | number)[][]
  cols: number[]
}

interface TableSortState {
  columnKey?: string | number
  order: 'ascend' | 'descend' | false
}

const missingSortState = ref<TableSortState | null>(null)
const misfillSortState = ref<TableSortState | null>(null)
const projectAnomalySortState = ref<TableSortState | null>(null)
const projectSummarySortState = ref<TableSortState | null>({
  columnKey: 'totalWorkHours',
  order: 'descend',
})

function adoptSorter(state: DataTableSortState | DataTableSortState[] | null, target: Ref<TableSortState | null>) {
  target.value = Array.isArray(state) ? state[0] ?? null : state
}

type SorterPayload = DataTableSortState | DataTableSortState[] | null
const onMissingSorter = (state: SorterPayload) => adoptSorter(state, missingSortState)
const onMisfillSorter = (state: SorterPayload) => adoptSorter(state, misfillSortState)
const onProjectAnomalySorter = (state: SorterPayload) => adoptSorter(state, projectAnomalySortState)
const onProjectSummarySorter = (state: SorterPayload) => adoptSorter(state, projectSummarySortState)

// 与表头排序保持一致：取当前排序列的比较器，按升/降序对导出数据做稳定排序
function sortForExport<T>(rows: T[], cols: DataTableColumns<T>, state: TableSortState | null): T[] {
  if (!state?.order) return rows
  const column = cols.find((col) => !('children' in col) && 'key' in col && col.key === state.columnKey)
  if (!column || 'children' in column || !('key' in column)) return rows
  const sorter = column.sorter
  const compare =
    typeof sorter === 'function'
      ? sorter
      : sorter && typeof sorter === 'object' && typeof sorter.compare === 'function'
        ? sorter.compare
        : null
  if (!compare) return rows
  const flag = state.order === 'ascend' ? 1 : -1
  return rows.slice().sort((a, b) => compare(a, b) * flag)
}

function exportWorkbook(sheets: ExportSheet[], fileLabel: string, condition = exportConditionText()) {
  const wb = XLSX.utils.book_new()
  for (const sheet of sheets) {
    const ws = XLSX.utils.aoa_to_sheet([[condition], sheet.header, ...sheet.rows])
    ws['!cols'] = sheet.cols.map((wch) => ({ wch }))
    ws['!merges'] = [{ s: { r: 0, c: 0 }, e: { r: 0, c: sheet.header.length - 1 } }]
    XLSX.utils.book_append_sheet(wb, ws, sheet.name)
  }
  const buffer = XLSX.write(wb, { bookType: 'xlsx', type: 'array' }) as ArrayBuffer
  const blob = new Blob([buffer], {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = `${fileLabel}_${dayjs().format('YYYYMMDD_HHmm')}.xlsx`
  link.click()
  URL.revokeObjectURL(link.href)
}

function missingSheet(): ExportSheet {
  return {
    name: '人员缺填明细',
    header: [
      '工号', '姓名', '类型', '薪资', '状态', '应填报', '已填报', '缺填',
      '缺填率(%)', '最长连续缺填', '最近缺填日', '入职/转岗日期', '离职日期',
    ],
    rows: sortForExport(missingRows.value, columns, missingSortState.value).map((row) => [
      row.empNo, row.name, row.empType, row.salType, row.status,
      row.expected, row.filled, row.missing, row.rate.toFixed(1),
      row.maxStreak, row.lastMiss ?? '', row.hire ?? '', row.leave ?? '',
    ]),
    cols: [10, 10, 8, 8, 8, 8, 8, 8, 10, 12, 12, 14, 12],
  }
}

function misfillSheet(): ExportSheet {
  return {
    name: '人员错填明细',
    header: [
      '工号', '姓名', '类型', '薪资', '状态', '生效入职', '离职日期',
      '无需填报/非研发天数', '工时不符天数', '工时差额(小时)', '最近错填日',
    ],
    rows: sortForExport(misfillRows.value, misfillColumns, misfillSortState.value).map((row) => [
      row.empNo, row.name, row.empType, row.salType, row.status,
      row.hire ?? '', row.leave ?? '', row.extraDays, row.diffDays, row.diffHours,
      row.lastDate ?? '',
    ]),
    cols: [10, 10, 8, 8, 8, 12, 12, 17, 12, 14, 12],
  }
}

function projectAnomalySheet(): ExportSheet {
  return {
    name: '人员项目异常明细',
    header: [
      '工号', '姓名', '类型', '薪资', '状态', '生效入职', '离职日期',
      '项目不存在数', '项目日期不匹配数',
    ],
    rows: sortForExport(projectAnomalyRows.value, projectAnomalyColumns, projectAnomalySortState.value).map((row) => [
      row.empNo, row.name, row.empType, row.salType, row.status,
      row.hire ?? '', row.leave ?? '', row.missingProjects, row.dateMismatchProjects,
    ]),
    cols: [10, 12, 8, 8, 10, 12, 12, 16, 20],
  }
}

function exportExcel() {
  if (!visiblePersons.value.length && !misfillRows.value.length && !projectAnomalyRows.value.length) return
  exportWorkbook([missingSheet(), misfillSheet(), projectAnomalySheet()], '工时填报异常明细')
}

function exportMissingExcel() {
  if (!missingRows.value.length) return
  exportWorkbook([missingSheet()], '人员缺填明细')
}

function exportMisfillExcel() {
  if (!misfillRows.value.length) return
  exportWorkbook([misfillSheet()], '人员错填明细')
}

function exportProjectAnomalyExcel() {
  if (!projectAnomalyRows.value.length) return
  exportWorkbook([projectAnomalySheet()], '人员项目异常明细')
}

function projectSummarySheet(): ExportSheet {
  return {
    name: '项目填报汇总',
    header: ['项目编号', '项目名称', '业务线', '开始日期', '结束日期', '工时汇总(小时)', '填报次数'],
    rows: sortForExport(projectSummaryRows.value, projectSummaryColumns, projectSummarySortState.value).map((row) => [
      row.projectCode,
      row.projectName ?? '',
      row.productType ?? '',
      row.startDate ?? '',
      row.endDate ?? '',
      row.totalWorkHours,
      row.times,
    ]),
    cols: [16, 40, 14, 12, 12, 14, 12],
  }
}

function exportProjectSummaryExcel() {
  if (!projectSummaryRows.value.length) return
  const filterLabel =
    projectSummaryFilter.value === 'all' ? '全部' : projectSummaryFilter.value === 'has' ? '有工时' : '无工时'
  const bizLineLabel =
    !projectSummaryBizLine.value || projectSummaryBizLine.value === 'all'
      ? '全部'
      : projectSummaryBizLine.value
  const condition = `查询条件：项目范围 02项目类（排除 AK/AN 生命周期）· 开始日期非空 · 工时筛选 ${filterLabel} · 业务线 ${bizLineLabel} · 导出时间 ${dayjs().format('YYYY-MM-DD HH:mm')}`
  exportWorkbook([projectSummarySheet()], '项目填报汇总', condition)
}

const idleHint = computed(() => (busy.value ? '数据加载中…' : '数据暂不可用'))

const emptyText = computed(() => {
  if (!overview.value) return idleHint.value
  return '当前筛选条件下暂无数据'
})

const envLabel = import.meta.env.VITE_ENV_LABEL
</script>

<template>
  <div class="page" :class="{ 'is-loading': loading }">
    <div v-if="loading" class="top-progress" role="progressbar" aria-label="数据查询中">
      <span></span>
    </div>
    <header class="top">
      <div class="top-head">
        <div class="title-group">
          <span class="title-badge" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 3v18h18" />
              <rect x="7" y="11" width="3" height="6" rx="1" />
              <rect x="12" y="7" width="3" height="10" rx="1" />
              <rect x="17" y="13" width="3" height="4" rx="1" />
            </svg>
          </span>
          <h1>工时填报数据分析</h1>
        </div>
        <div v-if="currentUser" class="account-bar">
          <n-avatar round :size="24" class="user-avatar">{{ avatarText }}</n-avatar>
          <span class="current-user">{{ currentUser.name }}（{{ currentUser.empNo }}）</span>
          <n-popconfirm
            positive-text="退出"
            negative-text="取消"
            @positive-click="onLogout"
          >
            <template #trigger>
              <n-button text size="small">
                <template #icon>
                  <n-icon aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
                      <polyline points="16 17 21 12 16 7" />
                      <line x1="21" y1="12" x2="9" y2="12" />
                    </svg>
                  </n-icon>
                </template>
                退出
              </n-button>
            </template>
            确认退出登录？
          </n-popconfirm>
        </div>
      </div>
      <div class="top-body">
        <div class="sub">
          数据范围 {{ rangeText }} · 实时分析
          <template v-if="envLabel"> · {{ envLabel }}</template>
          <template v-if="overview"> · 数据截至 {{ lastDataDate }}</template>
          <template v-if="busy"> · 数据加载中…</template>
        </div>
        <div class="top-right">
          <DataAsOfBadge :type="backendBadge.type" :text="backendBadge.text" />
        </div>
      </div>
    </header>

    <section class="filters-card">
      <div class="field">
        <label>日期</label>
        <n-date-picker
          type="daterange"
          clearable
          :value="filters.range"
          style="width: 260px"
          @update:value="onRangeChange"
        />
      </div>
      <div class="field">
        <label>月份</label>
        <n-select
          :value="filters.month"
          :options="monthOptions"
          style="width: 150px"
          @update:value="onMonthChange"
        />
      </div>
      <div class="field">
        <label>员工类型</label>
        <n-select
          :value="filters.empType"
          :options="empTypeOptions"
          style="width: 120px"
          @update:value="onEmpTypeChange"
        />
      </div>
      <div class="field">
        <label>薪资类型</label>
        <n-select
          :value="filters.salType"
          :options="salTypeOptions"
          style="width: 120px"
          @update:value="onSalTypeChange"
        />
      </div>
      <div class="field">
        <label>在职状态</label>
        <n-select
          :value="filters.status"
          :options="statusOptions"
          style="width: 130px"
          @update:value="onStatusChange"
        />
      </div>
      <div class="field">
        <label>搜索</label>
        <n-input v-model:value="filters.q" clearable placeholder="工号 / 姓名" style="width: 200px" />
      </div>
      <n-button secondary @click="onReset">
        <template #icon>
          <n-icon aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 12a9 9 0 1 0 3-6.7" />
              <polyline points="3 4 3 9 8 9" />
            </svg>
          </n-icon>
        </template>
        重置
      </n-button>
      <n-button secondary :loading="loading" @click="onRefresh">
        <template #icon>
          <n-icon aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M21 12a9 9 0 1 1-2.64-6.36" />
              <polyline points="21 3 21 9 15 9" />
            </svg>
          </n-icon>
        </template>
        刷新
      </n-button>
      <n-button
        secondary
        :disabled="!visiblePersons.length && !misfillRows.length && !projectAnomalyRows.length"
        @click="exportExcel"
      >
        <template #icon>
          <n-icon aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
              <polyline points="7 10 12 15 17 10" />
              <line x1="12" y1="15" x2="12" y2="3" />
            </svg>
          </n-icon>
        </template>
        导出 Excel
      </n-button>
      <span class="filters-hint">
        <template v-if="loading">数据查询中，请稍候…</template>
        <template v-else>人员/状态筛选项即时生效，月份或日期变更重新查询</template>
      </span>
    </section>

    <section id="sec-kpi" class="kpis">
      <KpiCard
        v-for="item in kpis"
        :key="item.label"
        :label="item.label"
        :value="item.value"
        :foot="item.foot"
        :foot-wrap="item.footWrap"
        :tone="item.tone"
      />
    </section>

    <ChartPanel
      id="sec-trend"
      class="trend-panel"
      title="每日缺填趋势"
      hint="柱状堆叠缺填与工时异常人日，折线为缺填率与 7 日移动平均"
      :height="300"
    >
      <EChart v-if="overview && overview.dates.length" :option="trendOption" />
      <div v-else class="panel-empty">
        <n-spin v-if="busy" size="small" />
        <span>{{ overview ? '当前区间暂无考勤数据' : idleHint }}</span>
      </div>
    </ChartPanel>

    <div class="grid-2">
      <ChartPanel id="sec-monthly" title="月度缺填概况" hint="正常 / 工时异常 / 缺填堆叠，顶部为缺填率" :height="260">
        <EChart v-if="visibleDays.length" :option="monthlyOption" />
        <div v-else class="panel-empty">
          <n-spin v-if="busy" size="small" />
          <span>{{ overview ? '当前筛选条件下暂无数据' : idleHint }}</span>
        </div>
      </ChartPanel>
      <ChartPanel id="sec-weekday" title="星期分布" hint="按考勤星期统计的缺填率" :height="260">
        <EChart v-if="visibleDays.length" :option="weekdayOption" />
        <div v-else class="panel-empty">
          <n-spin v-if="busy" size="small" />
          <span>{{ overview ? '当前筛选条件下暂无数据' : idleHint }}</span>
        </div>
      </ChartPanel>
    </div>

    <div class="grid-3">
      <ChartPanel id="sec-top" title="缺填人员 TOP 15" hint="按缺填人日排序，右侧为占其应填报日的比例" :height="300">
        <EChart v-if="visiblePersons.some((person) => person.missing > 0)" :option="topOption" />
        <div v-else class="panel-empty">
          <n-spin v-if="busy" size="small" />
          <span>{{ overview ? '当前筛选条件下没有缺填人员' : idleHint }}</span>
        </div>
      </ChartPanel>
      <ChartPanel id="sec-pareto" title="缺填集中度" hint="按人员缺填量降序累计，观察问题是否集中在少数人" :height="300">
        <EChart v-if="visiblePersons.some((person) => person.missing > 0)" :option="paretoOption" />
        <div v-else class="panel-empty">
          <n-spin v-if="busy" size="small" />
          <span>{{ overview ? '当前筛选条件下没有缺填数据' : idleHint }}</span>
        </div>
      </ChartPanel>
    </div>

    <section id="sec-missing" class="panel table-panel">
      <header class="table-head">
        <div>
          <h2>人员缺填明细</h2>
          <p>点击任意行查看该人员逐日缺填记录；表头可排序</p>
        </div>
        <div class="table-actions">
          <n-radio-group v-model:value="missingFilter" size="small">
            <n-radio-button value="all">全部</n-radio-button>
            <n-radio-button value="none">无缺填</n-radio-button>
            <n-radio-button value="missing">仅缺填</n-radio-button>
          </n-radio-group>
          <n-button
            size="small"
            secondary
            :disabled="!missingRows.length"
            @click="exportMissingExcel"
          >
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                  <polyline points="7 10 12 15 17 10" />
                  <line x1="12" y1="15" x2="12" y2="3" />
                </svg>
              </n-icon>
            </template>
            导出 Excel
          </n-button>
          <n-button
            v-if="notifyAllowed"
            size="small"
            secondary
            :disabled="!hasMissingPersons"
            :loading="notifyLoading === 'missing'"
            @click="onNotify('missing')"
          >
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
                  <path d="M13.7 21a2 2 0 0 1-3.4 0" />
                </svg>
              </n-icon>
            </template>
            发送通知
          </n-button>
        </div>
      </header>
      <n-data-table
        :columns="columns"
        :data="missingRows"
        :bordered="false"
        size="small"
        :scroll-x="1105"
        :row-key="(row: PersonRow) => row.empNo"
        :row-props="(row: PersonRow) => ({ style: 'cursor: pointer', onClick: () => openDrill(row) })"
        :pagination="{ pageSize: 15 }"
        @update:sorter="onMissingSorter"
      >
        <template #empty>
          <n-empty :description="emptyText" />
        </template>
      </n-data-table>
      <p class="misfill-summary">
        共 {{ fmt(missingSummary.persons) }} 人 · 应填报 {{ fmt(missingSummary.expected) }} 天 ·
        已填报 {{ fmt(missingSummary.filled) }} 天 · 缺填 {{ fmt(missingSummary.missing) }} 天 ·
        缺填率 {{ pct(missingSummary.expected ? missingSummary.rate : null) }}
      </p>
    </section>

    <section id="sec-misfill" class="panel table-panel">
      <header class="table-head">
        <div>
          <h2>人员错填明细</h2>
          <p>统计已填报工时中的异常：无需填报（含转非研发后的日期）仍提交了工时，或填报工时与考勤工时不一致；点击行查看明细</p>
        </div>
        <div class="table-actions">
          <n-button
            size="small"
            secondary
            :disabled="!misfillRows.length"
            @click="exportMisfillExcel"
          >
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                  <polyline points="7 10 12 15 17 10" />
                  <line x1="12" y1="15" x2="12" y2="3" />
                </svg>
              </n-icon>
            </template>
            导出 Excel
          </n-button>
          <n-button
            v-if="notifyAllowed"
            size="small"
            secondary
            :disabled="!hasMisfillPersons"
            :loading="notifyLoading === 'misfill'"
            @click="onNotify('misfill')"
          >
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
                  <path d="M13.7 21a2 2 0 0 1-3.4 0" />
                </svg>
              </n-icon>
            </template>
            发送通知
          </n-button>
        </div>
      </header>
      <n-data-table
        :columns="misfillColumns"
        :data="misfillRows"
        :bordered="false"
        size="small"
        :scroll-x="1060"
        :row-key="(row: MisfillRow) => row.empNo"
        :row-props="(row: MisfillRow) => ({
          style: 'cursor: pointer',
          onClick: () => openMisfill(row),
        })"
        :pagination="{ pageSize: 15 }"
        @update:sorter="onMisfillSorter"
      >
        <template #empty>
          <n-empty :description="overview ? '当前筛选条件下没有错填记录' : idleHint" />
        </template>
      </n-data-table>
      <p class="misfill-summary">
        共 {{ misfillSummary.persons }} 人 · 无需填报
        {{ misfillSummary.extraDays - misfillSummary.nonRdDays }} 天 · 非研发
        {{ misfillSummary.nonRdDays }} 天 · 工时不符 {{ misfillSummary.diffDays }} 天 · 工时差额合计
        {{ misfillSummary.diffHours }} 小时
      </p>
    </section>

    <section id="sec-project-anomaly" class="panel table-panel">
      <header class="table-head">
        <div>
          <h2>人员项目异常明细</h2>
          <p>统计报告中的项目不存在、项目日期不匹配异常，按报告与项目去重计数；点击行查看明细，表头可排序</p>
        </div>
        <div class="table-actions">
          <n-button size="small" secondary :disabled="!projectAnomalyRows.length" @click="exportProjectAnomalyExcel">
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                  <polyline points="7 10 12 15 17 10" />
                  <line x1="12" y1="15" x2="12" y2="3" />
                </svg>
              </n-icon>
            </template>
            导出 Excel
          </n-button>
          <n-button
            v-if="notifyAllowed"
            size="small"
            secondary
            :disabled="!hasProjectAnomalyPersons"
            :loading="notifyLoading === 'project'"
            @click="onNotify('project')"
          >
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
                  <path d="M13.7 21a2 2 0 0 1-3.4 0" />
                </svg>
              </n-icon>
            </template>
            发送通知
          </n-button>
        </div>
      </header>
      <n-data-table
        :columns="projectAnomalyColumns"
        :data="projectAnomalyRows"
        :bordered="false"
        size="small"
        :scroll-x="820"
        :row-key="(row: ProjectAnomalyPerson) => row.empNo"
        :row-props="projectAnomalyRowProps"
        :pagination="{ pageSize: 15 }"
        @update:sorter="onProjectAnomalySorter"
      >
        <template #empty>
          <n-empty :description="overview ? '当前筛选条件下没有项目异常记录' : idleHint" />
        </template>
      </n-data-table>
      <p v-if="overview" class="misfill-summary">
        共 {{ fmt(projectAnomalySummary.persons) }} 人 · 项目不存在 {{ fmt(projectAnomalySummary.missing) }} 次 ·
        项目日期不匹配 {{ fmt(projectAnomalySummary.dateMismatch) }} 次 · 合计 {{ fmt(projectAnomalySummary.total) }} 次
      </p>
    </section>

    <section id="sec-never" class="panel">
      <header>
        <h2>参考：从未填报过工时的人员</h2>
        <p>考勤存在应填报日、但区间内一次工时都未提交的人员，单独列出供排查漏报</p>
      </header>
      <n-data-table
        v-if="visibleNever.length"
        :columns="neverColumns"
        :data="visibleNever"
        :bordered="false"
        size="small"
        :max-height="320"
        :scroll-x="830"
        :row-key="(row: NeverReporter) => row.empNo"
      />
      <n-empty v-else :description="overview ? '当前区间没有从未填报的人员' : idleHint" />
    </section>

    <section id="sec-project-summary" class="panel table-panel">
      <header class="table-head">
        <div>
          <h2>项目填报汇总</h2>
          <p>统计 02项目类项目（排除 AK/AN 生命周期）的填报工时合计与填报次数，不随上方日期与人员筛选变化；表头可排序</p>
        </div>
        <div class="table-actions">
          <n-radio-group v-model:value="projectSummaryFilter" size="small">
            <n-radio-button value="all">全部</n-radio-button>
            <n-radio-button value="has">有工时</n-radio-button>
            <n-radio-button value="none">无工时</n-radio-button>
          </n-radio-group>
          <n-select
            v-model:value="projectSummaryBizLine"
            size="small"
            filterable
            clearable
            :consistent-menu-width="false"
            :render-label="renderBizLineLabel"
            :options="projectSummaryBizLineOptions"
            style="width: 200px"
          />
          <n-button size="small" secondary :disabled="!projectSummaryRows.length" @click="exportProjectSummaryExcel">
            <template #icon>
              <n-icon aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                  <polyline points="7 10 12 15 17 10" />
                  <line x1="12" y1="15" x2="12" y2="3" />
                </svg>
              </n-icon>
            </template>
            导出 Excel
          </n-button>
        </div>
      </header>
      <n-data-table
        :columns="projectSummaryColumns"
        :data="projectSummaryRows"
        :bordered="false"
        size="small"
        :scroll-x="1030"
        :row-key="(row: ProjectSummary) => row.projectCode"
        :pagination="{ pageSize: 15 }"
        @update:sorter="onProjectSummarySorter"
      >
        <template #empty>
          <n-empty :description="overview ? '当前筛选条件下没有项目填报汇总数据' : idleHint" />
        </template>
      </n-data-table>
      <p v-if="overview" class="misfill-summary">
        共 {{ fmt(projectSummaryStats.total) }} 个项目 · 有工时 {{ fmt(projectSummaryStats.has) }} 个 ·
        无工时 {{ fmt(projectSummaryStats.none) }} 个
      </p>
    </section>

    <section class="panel notes" style="display: none;">
      <header>
        <h2>统计口径说明</h2>
        <p>研发范围、应填报判定与已填报判定如下</p>
      </header>
      <ul>
        <li>
          <b>研发范围：</b>以工时填报表中出现过的人员为准（启用状态）；研发类型变动记录标为“非研发”的日期区间不纳入应填统计。
        </li>
        <li>
          <b>应填报判定：</b>最终工时 &gt; 0 且非节日即须填报；月薪取 work_hours，时薪取 total_work_hours，节日工时按 0 处理；考勤日期需落在任职区间内。
        </li>
        <li>
          <b>薪资与任职：</b>薪资类型取值优先级为 薪资类型变动记录（逐日生效，含起止日）&gt; 离职人员薪资类型维护表 &gt; 人员表；转岗日期合法时替代入职日期，超过离职日期不再需要填报。
        </li>
        <li>
          <b>已填报与异常：</b>同一工号同一天存在审批中或审批通过的记录即视为已填报；填报总工时必须与当天最终考勤工时相等（按 0.001 小时精度比较），同人同日多条有效填报也计为工时异常。
        </li>
        <li>
          <b>历史说明：</b>2026-08 之前的考勤来自审核表，无工作类型，按“有工时即应填”近似，结果仅供参考。
        </li>
      </ul>
    </section>

    <n-modal v-model:show="drillOpen" preset="card" style="width: min(860px, 94vw)" :title="drillTitle">
      <div v-if="drillRows" class="drill-meta">
        <div class="drill-tags">
          <span
            class="wh-tag"
            :class="drillRows.empType === 'IDL' ? 'idl' : drillRows.empType === 'DL' ? 'dl' : ''"
          >{{ drillRows.empType || '-' }}</span>
          <span class="wh-tag" :class="drillRows.salType === '时薪' ? 'hourly' : 'monthly'">
            {{ drillRows.salType }}
          </span>
          <span
            class="wh-tag"
            :class="drillRows.status === '已离职' ? 'left' : drillRows.status === '在职' ? 'active' : 'unmatched'"
          >{{ drillRows.status }}</span>
          <span class="meta">生效入职 <b>{{ drillRows.hire || '-' }}</b></span>
          <span v-if="drillRows.leave" class="meta">离职日期 <b>{{ drillRows.leave }}</b></span>
          <span v-if="drillRows.attName && drillRows.attName !== drillRows.name" class="meta">
            考勤姓名「{{ drillRows.attName }}」
          </span>
        </div>
        <div class="drill-stats">
          <div><span>应填报</span><b>{{ drillRows.expected }} 天</b></div>
          <div><span>已填报</span><b class="ok">{{ drillRows.filled }} 天</b></div>
          <div><span>缺填</span><b class="bad">{{ drillRows.missing }} 天</b></div>
          <div><span>缺填率</span><b class="bad">{{ drillRows.rate.toFixed(1) }}%</b></div>
          <div><span>缺填日工作时长</span><b>{{ drillMeta?.missHours ?? '-' }}</b></div>
          <div><span>最长连续缺填</span><b>{{ drillRows.maxStreak }} 天</b></div>
          <div><span>最近缺填日</span><b>{{ drillRows.lastMiss || '-' }}</b></div>
          <div class="wide"><span>分月缺填（YYYY-MM 天数）</span><b>{{ drillMeta?.monthText }}</b></div>
        </div>
        <p class="drill-note">
          共 {{ drillRows.expected }} 个应填报日，已填报 {{ drillRows.filled }} 天；下表仅列出缺填记录。
        </p>
      </div>
      <n-data-table
        :columns="drillColumns"
        :data="drillDays"
        size="small"
        :max-height="420"
        :scroll-x="710"
        :row-key="(row: PersonDay) => `${row.empNo}-${row.date}`"
      >
        <template #empty>
          <n-empty description="该人员当前区间没有缺填记录" />
        </template>
      </n-data-table>
    </n-modal>

    <n-modal
      v-model:show="misfillOpen"
      preset="card"
      style="width: min(760px, 94vw)"
      :title="misfillTitle"
    >
      <div v-if="misfillActive" class="drill-meta">
        <div class="drill-tags">
          <span
            class="wh-tag"
            :class="misfillActive.empType === 'IDL' ? 'idl' : misfillActive.empType === 'DL' ? 'dl' : ''"
          >{{ misfillActive.empType || '-' }}</span>
          <span class="wh-tag" :class="misfillActive.salType === '时薪' ? 'hourly' : 'monthly'">
            {{ misfillActive.salType }}
          </span>
          <span
            class="wh-tag"
            :class="misfillActive.status === '已离职' ? 'left' : misfillActive.status === '在职' ? 'active' : 'unmatched'"
          >{{ misfillActive.status }}</span>
          <span class="meta">生效入职 <b>{{ misfillActive.hire || '-' }}</b></span>
          <span v-if="misfillActive.leave" class="meta">
            离职日期 <b>{{ misfillActive.leave }}</b>
          </span>
          <span
            v-if="misfillActive.attName && misfillActive.attName !== misfillActive.name"
            class="meta"
          >
            考勤姓名「{{ misfillActive.attName }}」
          </span>
        </div>
        <div class="drill-stats">
          <div>
            <span>无需填报</span><b class="bad">{{ misfillActive.extraDays - misfillActive.nonRdDays }} 天</b>
          </div>
          <div v-if="misfillActive.nonRdDays">
            <span>非研发</span><b class="violet">{{ misfillActive.nonRdDays }} 天</b>
          </div>
          <div><span>工时不符</span><b class="warn">{{ misfillActive.diffDays }} 天</b></div>
          <div><span>工时差额</span><b class="violet">{{ misfillActive.diffHours }} 小时</b></div>
          <div><span>最近错填日</span><b>{{ misfillActive.lastDate || '-' }}</b></div>
        </div>
        <p class="drill-note">
          考勤工时 ≤ 0 或属于节日的日期无需填报，提交工时即记为「无需填报」；转非研发后的日期提交工时记为「非研发」；填报总工时与考勤工时不一致记为「工时不符」（差额 = 填报 − 考勤）。
        </p>
      </div>
      <n-data-table
        :columns="misfillDayColumns"
        :data="misfillDays"
        size="small"
        :max-height="420"
        :row-key="(row: MisfillDay) => `${row.date}-${row.kind}`"
      >
        <template #empty>
          <n-empty description="该人员当前区间没有错填记录" />
        </template>
      </n-data-table>
    </n-modal>

    <n-modal
      v-model:show="projectAnomalyOpen"
      preset="card"
      class="project-anomaly-modal"
      style="width: min(960px, 94vw)"
      :title="projectAnomalyTitle"
    >
      <div v-if="projectAnomalyActive" class="drill-meta">
        <div class="drill-tags">
          <span
            class="wh-tag"
            :class="projectAnomalyActive.empType === 'IDL' ? 'idl' : projectAnomalyActive.empType === 'DL' ? 'dl' : ''"
          >{{ projectAnomalyActive.empType || '-' }}</span>
          <span class="wh-tag" :class="projectAnomalyActive.salType === '时薪' ? 'hourly' : 'monthly'">
            {{ projectAnomalyActive.salType }}
          </span>
          <span
            class="wh-tag"
            :class="projectAnomalyActive.status === '已离职' ? 'left' : projectAnomalyActive.status === '在职' ? 'active' : 'unmatched'"
          >{{ projectAnomalyActive.status }}</span>
          <span class="meta">生效入职 <b>{{ projectAnomalyActive.hire || '-' }}</b></span>
          <span v-if="projectAnomalyActive.leave" class="meta">离职日期 <b>{{ projectAnomalyActive.leave }}</b></span>
        </div>
        <div class="drill-stats project-anomaly-stats">
          <div><span>项目不存在</span><b class="bad">{{ projectAnomalyActive.missingProjects }} 次</b></div>
          <div><span>项目日期不匹配</span><b class="warn">{{ projectAnomalyActive.dateMismatchProjects }} 次</b></div>
        </div>
        <p class="drill-note">
          同一报告的同一项目只计一次，不同报告分别计数。项目开始日期必须存在，报告日期须在项目起止日期内（含起止日）；未结束的项目不限制结束日期。
        </p>
      </div>
      <n-data-table
        class="project-anomaly-detail-table"
        :columns="projectAnomalyDetailColumns"
        :data="projectAnomalyDetails"
        size="small"
        :max-height="420"
        :row-key="(row: ProjectAnomaly) => JSON.stringify([row.reportId, row.projectCode])"
      >
        <template #empty>
          <n-empty description="该人员当前区间没有项目异常记录" />
        </template>
      </n-data-table>
    </n-modal>

    <nav class="anchor-nav" aria-label="页面板块导航">
      <button
        v-for="anchor in sectionAnchors"
        :key="anchor.id"
        type="button"
        class="anchor-item"
        :class="{ active: activeAnchor === anchor.id }"
        :aria-current="activeAnchor === anchor.id ? 'true' : undefined"
        @click="jumpTo(anchor.id)"
      >
        {{ anchor.label }}
      </button>
    </nav>

    <button v-show="showBackTop" type="button" class="back-top" aria-label="回到顶部" @click="backToTop">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <line x1="12" y1="19" x2="12" y2="5" />
        <polyline points="5 12 12 5 19 12" />
      </svg>
    </button>
  </div>
</template>

<style scoped>
.panel-empty {
  gap: 8px;
}
</style>

<style>
.wh-tag {
  display: inline-block;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  line-height: 18px;
  background: #f2f4f8;
  color: #5b6678;
  white-space: nowrap;
}
.wh-tag.idl {
  background: #e8f0ff;
  color: #1f57c3;
}
.wh-tag.dl {
  background: #e6f7f1;
  color: #0b7a5c;
}
.wh-tag.hourly {
  background: #fff4e2;
  color: #9a6200;
}
.wh-tag.monthly {
  background: #eef0ff;
  color: #4a4fb0;
}
.wh-tag.left {
  background: #f2f4f8;
  color: #8a93a6;
}
.wh-tag.active {
  background: #e6f7f1;
  color: #0b7a5c;
}
.wh-tag.unmatched {
  background: #fdecec;
  color: #b3262b;
}
.wh-tag.bad {
  background: #fdecec;
  color: #b3262b;
}
.wh-tag.warn {
  background: #fff4e2;
  color: #9a6200;
}
.wh-tag.violet {
  background: #f0ebff;
  color: #6a46c8;
}
.wh-num-ok {
  color: #0f9d76;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.wh-num-bad {
  color: #e5484d;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.wh-num-warn {
  color: #e08a00;
  font-variant-numeric: tabular-nums;
}
.wh-num-violet {
  color: #7c5cd6;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.wh-num-dim {
  color: #a6b0c0;
  font-variant-numeric: tabular-nums;
}
.wh-hours-ok {
  color: #0f9d76;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.wh-hours-bad {
  color: #e5484d;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.wh-rate-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: flex-end;
}
.wh-rate-text {
  font-variant-numeric: tabular-nums;
}
.wh-rate-bar {
  width: 56px;
  height: 6px;
  border-radius: 3px;
  background: #f0f2f6;
  overflow: hidden;
  flex: none;
}
.wh-rate-bar > i {
  display: block;
  height: 100%;
  border-radius: 3px;
}
.wh-rate-bar > i.ok {
  background: #0f9d76;
}
.wh-rate-bar > i.warn {
  background: #e08a00;
}
.wh-rate-bar > i.bad {
  background: #e5484d;
}
.drill-meta {
  margin-bottom: 14px;
}
.drill-tags {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.drill-tags .meta {
  font-size: 12px;
  color: #7c8798;
}
.drill-tags .meta b {
  color: #1c2331;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.drill-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px 18px;
  padding: 12px 14px;
  border: 1px solid #eef1f5;
  border-radius: 10px;
  background: #f8fafc;
}
.drill-stats > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.drill-stats > div.wide {
  grid-column: 1 / -1;
}
.drill-stats span {
  font-size: 12px;
  color: #7c8798;
}
.drill-stats b {
  font-size: 15px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.drill-stats b.ok {
  color: #0f9d76;
}
.drill-stats b.bad {
  color: #e5484d;
}
.drill-stats b.warn {
  color: #e08a00;
}
.drill-stats b.violet {
  color: #7c5cd6;
}
.project-anomaly-stats {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.project-anomaly-detail-table .n-data-table-table {
  table-layout: fixed;
}
.project-anomaly-detail-table .n-data-table-td,
.project-anomaly-detail-table .n-data-table-th {
  overflow-wrap: anywhere;
  white-space: normal;
}
.project-anomaly-detail-table .wh-tag {
  white-space: normal;
  max-width: 100%;
  box-sizing: border-box;
}
#sec-project-anomaly .n-data-table-tr:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: -2px;
}
.misfill-summary {
  margin: 10px 0 0;
  font-size: 12px;
  color: #7c8798;
  font-variant-numeric: tabular-nums;
}
.table-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}
.table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.trend-panel {
  margin-bottom: 16px;
}
.table-head > div {
  min-width: 0;
}
.table-head > .n-button {
  flex: none;
}
.drill-note {
  margin: 10px 0 0;
  font-size: 12px;
  color: #7c8798;
}
.wh-copy-cell {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
}
.wh-copy-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: none;
  color: #9aa4b2;
  cursor: pointer;
  opacity: 0.45;
  transition: opacity 0.15s, color 0.15s, background-color 0.15s;
}
.wh-copy-btn svg {
  width: 13px;
  height: 13px;
}
.wh-copy-cell:hover .wh-copy-btn {
  opacity: 1;
}
.wh-copy-btn:hover {
  color: var(--accent);
  background: rgba(47, 111, 235, 0.1);
}
</style>
