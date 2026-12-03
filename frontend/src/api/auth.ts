import { request } from './http'

export interface LoginPayload {
  empNo: string
  password: string
}

export interface LoginResult {
  token: string
  empNo: string
  name: string
}

export interface LoginUser {
  empNo: string
  name: string
  workStatus: string
}

export const authApi = {
  login: (payload: LoginPayload) =>
    request<LoginResult>({ url: '/auth/login', method: 'post', data: payload }),
  logout: () => request<void>({ url: '/auth/logout', method: 'post' }),
  me: () => request<LoginUser>({ url: '/auth/me' }),
  notifyPermission: () => request<boolean>({ url: '/auth/notify-permission' }),
}
