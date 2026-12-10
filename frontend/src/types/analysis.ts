export interface OverviewBucket {
  expected: number
  filled: number
}

export interface OverviewStats {
  rosterPersons: number
  hrRows: number
  transferApplied: number
  badTransfer: number
  noHrMatch: number
  outsideRangeDays: number
  leftPersons: number
  monthlyPersons: number
  hourlyPersons: number
  monthly: OverviewBucket
  hourly: OverviewBucket
  mismatch: number
  monthlyRestDays: number
  holidayDays: number
}

export interface OverviewMeta {
  generatedAt: string
  dateStart: string
  dateEnd: string
  totalDates: number
  months: string[]
  persons: number
  expected: number
  filled: number
  stats: OverviewStats
}

export interface OverviewPerson {
  empNo: string
  name: string
  empType: string
  attName: string
  salType: string
  hire: string | null
  leave: string | null
  status: string
  expected: number
  filled: number
  missing: number
  mismatch: number
  expHours: number
  repHours: number
  extra: number
  maxStreak: number
  lastMiss: string | null
}

export interface PersonRow extends OverviewPerson {
  rate: number
}

export interface PersonDay {
  empNo: string
  date: string
  workType: string
  hours: number
  reported: number
  reportHours: number
  salType: string
  reportCount: number
  mismatch: number
}

export interface ExtraDay {
  empNo: string
  date: string
  workType: string
  hours: number
  reportHours: number
  salType: string
  kind: '无需填报' | '非研发'
}

export interface NeverReporter {
  empNo: string
  name: string
  empType: string
  expected: number
  salType: string
  status: string
  hire: string | null
  leave: string | null
}

export interface ProjectAnomalyPerson {
  empNo: string
  name: string
  empType: string
  salType: string
  status: string
  hire: string | null
  leave: string | null
  missingProjects: number
  dateMismatchProjects: number
}

export interface ProjectAnomaly {
  empNo: string
  reportId: string
  reportDate: string
  projectCode: string | null
  projectName: string
  startDate: string | null
  endDate: string | null
  kind: '项目不存在' | '项目日期不匹配'
  reason: '项目不存在' | '开始日期缺失' | '填报日期早于项目开始日期' | '填报日期晚于项目结束日期'
}

export interface ProjectSummary {
  projectCode: string
  projectName: string
  specModel: string | null
  productType: string | null
  startDate: string
  endDate: string | null
  totalWorkHours: number
  times: number
}

export interface OverviewResponse {
  meta: OverviewMeta
  dates: string[]
  persons: OverviewPerson[]
  personDays: PersonDay[]
  extraDays: ExtraDay[]
  neverReporter: NeverReporter[]
  projectAnomalyPersons: ProjectAnomalyPerson[]
  projectAnomalies: ProjectAnomaly[]
  projectSummaries: ProjectSummary[]
}
