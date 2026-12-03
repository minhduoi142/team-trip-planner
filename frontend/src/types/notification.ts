import type { IsoInstant } from './api'

/** Đồng bộ với backend: com.tripplanner.notification.dto.NotificationDtos */

/** 4 công tắc email cũ bắt buộc; các trường sau có thể bỏ trống (= giữ nguyên) */
export interface NotificationPrefsRequest {
  emailEnabled: boolean
  countdownEnabled: boolean
  memberEnabled: boolean
  expenseEnabled: boolean
  planningEnabled?: boolean | null
  /** true = email đếm ngược mỗi ngày; false = chỉ các mốc 7-3-1-0 */
  countdownEmailDaily?: boolean | null
  pushEnabled?: boolean | null
  pushCountdownEnabled?: boolean | null
  pushPlanningEnabled?: boolean | null
  pushMemberEnabled?: boolean | null
  pushExpenseEnabled?: boolean | null
  pushChatEnabled?: boolean | null
  pushHideContent?: boolean | null
}

export interface NotificationSettingsResponse {
  /** Email đã xác minh, null = chưa có */
  notifyEmail: string | null
  /** Email đang chờ xác minh (null nếu không có hoặc đã hết hạn) */
  pendingEmail: string | null
  pendingExpiresAt: IsoInstant | null
  /** Máy chủ đã cấu hình gửi mail chưa */
  mailConfigured: boolean
  emailEnabled: boolean
  countdownEnabled: boolean
  memberEnabled: boolean
  expenseEnabled: boolean
  planningEnabled: boolean
  countdownEmailDaily: boolean
  pushEnabled: boolean
  pushCountdownEnabled: boolean
  pushPlanningEnabled: boolean
  pushMemberEnabled: boolean
  pushExpenseEnabled: boolean
  pushChatEnabled: boolean
  pushHideContent: boolean
}

export interface NotifyEmailRequest {
  email: string
}

export interface VerifyEmailRequest {
  token: string
}

export interface VerifyEmailResponse {
  email: string
}

export interface UnsubscribeRequest {
  token: string
}

export type NotificationCategory = 'COUNTDOWN' | 'MEMBER' | 'EXPENSE' | 'PLANNING' | 'CHAT'

/** Tắt/bật mọi email của 1 chuyến (kể cả đếm ngược) */
export interface TripMuteRequest {
  muted: boolean
}

export interface TripMuteResponse {
  muted: boolean
}

export interface UnsubscribeResponse {
  scope: 'ALL' | 'CATEGORY' | 'TRIP'
  /** Khi scope = CATEGORY, ngược lại null */
  category: NotificationCategory | null
  /** Khi scope = TRIP (null nếu chuyến đã bị xoá) */
  tripTitle: string | null
}
