/** Tóm tắt chat bằng AI (docs/sdd-chat-summary.md). Copy 1:1 từ ChatSummaryDtos.java. */

/** UNREAD: các tin sau mốc đã đọc của mình. LAST_24H: các tin trong 24 giờ qua. */
export type ChatSummaryScope = 'UNREAD' | 'LAST_24H'

export interface ChatSummaryRequest {
  scope: ChatSummaryScope
}

/** Một dòng tóm tắt. refs: id tin nhắn làm nguồn (0–3), luôn nằm trong đoạn đã tóm tắt. */
export interface SummaryItemResponse {
  text: string
  /** Người hỏi (openQuestions) / người làm (actionItems) */
  person: string | null
  refs: number[]
}

export interface ChatSummaryResponse {
  overview: string
  decisions: SummaryItemResponse[]
  openQuestions: SummaryItemResponse[]
  actionItems: SummaryItemResponse[]
  highlights: SummaryItemResponse[]
  scope: ChatSummaryScope
  fromMessageId: number
  toMessageId: number
  messageCount: number
  /** Đoạn quá dài: chỉ tóm phần gần nhất */
  truncated: boolean
  /** Lấy từ cache (đã có người tóm cùng đoạn này) */
  cached: boolean
  generatedAt: string
  providerLabel: string
}

/** available: máy chủ có AI. enabled: Trưởng nhóm đã bật cho chuyến. providers: theo thứ tự thử. */
export interface ChatAiSettingsResponse {
  available: boolean
  enabled: boolean
  providers: string[]
}

export interface UpdateChatAiRequest {
  enabled: boolean
}
