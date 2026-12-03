import { api } from '@/lib/api'
import type { PushConfigResponse, PushDeviceResponse, PushSubscriptionRequest, PushTestResponse } from '@/types/push'

export const pushApi = {
  config: () => api.get<PushConfigResponse>('/push/config').then((r) => r.data),
  /** Upsert theo endpoint: gọi lại mỗi lần mở app để cập nhật "lần cuối thấy" */
  subscribe: (body: PushSubscriptionRequest) =>
    api.put<PushDeviceResponse>('/push/subscriptions', body).then((r) => r.data),
  devices: () => api.get<PushDeviceResponse[]>('/push/subscriptions').then((r) => r.data),
  remove: (id: number) => api.delete<void>(`/push/subscriptions/${id}`).then(() => undefined),
  test: () => api.post<PushTestResponse>('/push/test').then((r) => r.data),
}
