import { api } from '@/lib/api'
import type {
  ChatAiSettingsResponse,
  ChatSummaryResponse,
  ChatSummaryScope,
  UpdateChatAiRequest,
} from '@/types/chatSummary'

/** Gọi AI có thể mất tới ~60 giây (nhà cung cấp chính + dự phòng) */
const SUMMARY_TIMEOUT_MS = 70_000

/** Tóm tắt chat bằng AI (docs/sdd-chat-summary.md) */
export const chatSummaryApi = {
  settings: (tripId: number) => api.get<ChatAiSettingsResponse>(`/trips/${tripId}/chat-ai`).then((r) => r.data),
  update: (tripId: number, body: UpdateChatAiRequest) =>
    api.put<ChatAiSettingsResponse>(`/trips/${tripId}/chat-ai`, body).then((r) => r.data),
  summarize: (tripId: number, scope: ChatSummaryScope) =>
    api
      .post<ChatSummaryResponse>(`/trips/${tripId}/chat/summary`, { scope }, { timeout: SUMMARY_TIMEOUT_MS })
      .then((r) => r.data),
}
