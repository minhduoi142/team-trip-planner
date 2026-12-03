import type { IsoInstant } from './api'

/** Đồng bộ với backend: com.tripplanner.push.dto.PushDtos */

/** enabled = máy chủ có cặp khoá VAPID hợp lệ và đang bật */
export interface PushConfigResponse {
  enabled: boolean
  vapidPublicKey: string | null
}

/** Đúng hình dạng PushSubscription.toJSON() của trình duyệt */
export interface PushSubscriptionRequest {
  endpoint: string
  keys: PushKeys
}

export interface PushKeys {
  p256dh: string
  auth: string
}

export interface PushDeviceResponse {
  id: number
  deviceLabel: string
  createdAt: IsoInstant
  lastSeenAt: IsoInstant
  lastSuccessAt: IsoInstant | null
}

/** delivered = số thiết bị dịch vụ đẩy đã nhận; devices = tổng số thiết bị đã thử */
export interface PushTestResponse {
  delivered: number
  devices: number
}
