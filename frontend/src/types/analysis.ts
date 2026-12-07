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

export interface OverviewResponse {
  meta: OverviewMeta
  dates: string[]
  persons: OverviewPerson[]
  personDays: PersonDay[]
  extraDays: ExtraDay[]
  neverReporter: NeverReporter[]
}
