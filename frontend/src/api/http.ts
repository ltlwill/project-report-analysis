import axios, { type AxiosRequestConfig } from 'axios'
import { clearAuth, getToken } from './token'

interface ApiEnvelope<T> {
  code: number
  msg: string
  data: T
}

const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
})

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  (error) => {
    if (axios.isAxiosError(error) && error.response?.status === 401) {
      clearAuth()
      if (window.location.pathname !== '/login') {
        const redirect = encodeURIComponent(window.location.pathname + window.location.search)
        window.location.replace(`/login?redirect=${redirect}`)
      }
    }
    return Promise.reject(error)
  },
)

export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  try {
    const response = await http.request<ApiEnvelope<T>>(config)
    const body = response.data
    if (body.code !== 0) {
      throw new Error(body.msg || '请求失败')
    }
    return body.data
  } catch (error) {
    if (axios.isAxiosError(error)) {
      const payload = error.response?.data as Partial<ApiEnvelope<unknown>> | undefined
      if (payload?.msg) {
        throw new Error(payload.msg)
      }
      const status = error.response?.status
      if (error.code === 'ECONNABORTED') {
        throw new Error('请求超时，请稍后重试')
      }
      if (status && status >= 500) {
        throw new Error('服务暂时不可用，请稍后重试')
      }
      if (!error.response) {
        throw new Error('无法连接服务，请检查网络后重试')
      }
      throw new Error(error.message || '网络请求失败')
    }
    throw error instanceof Error ? error : new Error('网络请求失败')
  }
}
