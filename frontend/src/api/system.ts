import { request } from './http'

export interface PingResult {
  app: string
  status: string
  time: string
  javaVersion: string
}

export interface DbCheckResult {
  ok: boolean
  message: string
}

export const systemApi = {
  ping: () => request<PingResult>({ url: '/system/ping' }),
  dbCheck: () => request<DbCheckResult>({ url: '/system/db-check' }),
}
