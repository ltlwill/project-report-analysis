import { request } from './http'

export interface NotifyMessage {
  empNo: string
  msg: string
}

export const notifyApi = {
  send(messages: NotifyMessage[]) {
    return request<number>({
      url: '/notify/send',
      method: 'post',
      data: { messages },
      timeout: 30000,
    })
  },
}
