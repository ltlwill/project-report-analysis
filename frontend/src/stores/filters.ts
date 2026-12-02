import { defineStore } from 'pinia'
import dayjs from 'dayjs'

export type EmpTypeFilter = 'all' | 'IDL' | 'DL'
export type SalaryTypeFilter = 'all' | '月薪' | '时薪'
export type StatusFilter = 'all' | '在职' | '已离职'
export type DateRange = [number, number] | null

function currentMonth() {
  return dayjs().format('YYYY-MM')
}

function currentMonthRange(): [number, number] {
  const start = dayjs().startOf('month')
  return [start.valueOf(), start.endOf('month').valueOf()]
}

export const useFilterStore = defineStore('filters', {
  state: () => ({
    range: currentMonthRange() as DateRange,
    month: currentMonth() as string,
    empType: 'all' as EmpTypeFilter,
    salType: 'all' as SalaryTypeFilter,
    status: 'all' as StatusFilter,
    q: '',
  }),
  actions: {
    reset() {
      this.range = currentMonthRange()
      this.month = currentMonth()
      this.empType = 'all'
      this.salType = 'all'
      this.status = 'all'
      this.q = ''
    },
  },
})
