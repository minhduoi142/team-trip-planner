import { api } from '@/lib/api'
import type {
  ChatImageUploadResponse,
  EditMessageRequest,
  MessagePageResponse,
  MessageResponse,
  SendMessageRequest,
  UnreadCountResponse,
} from '@/types/chat'

/** Chat nhóm (docs/sdd-trip-chat.md): gửi qua REST, nhận tức thời qua WebSocket (hooks/useChatSocket.ts). */
export const chatApi = {
  /** before: trang cũ hơn tin này (bỏ trống = mới nhất) */
  before: (tripId: number, before?: number) =>
    api
      .get<MessagePageResponse>(`/trips/${tripId}/messages`, { params: before ? { before } : undefined })
      .then((r) => r.data),
  /** Tin mới hơn tin này: bù sau khi kết nối lại / hỏi định kỳ */
  after: (tripId: number, after: number) =>
    api.get<MessagePageResponse>(`/trips/${tripId}/messages`, { params: { after } }).then((r) => r.data),
  send: (tripId: number, body: SendMessageRequest) =>
    api.post<MessageResponse>(`/trips/${tripId}/messages`, body).then((r) => r.data),
  edit: (id: number, body: EditMessageRequest) => api.put<MessageResponse>(`/messages/${id}`, body).then((r) => r.data),
  remove: (id: number) => api.delete<MessageResponse>(`/messages/${id}`).then((r) => r.data),
  markRead: (tripId: number, lastReadId: number) =>
    api.put<UnreadCountResponse>(`/trips/${tripId}/messages/read`, { lastReadId }).then((r) => r.data),
  /** multipart: phải ghi đè Content-Type (xem api/media.ts) */
  uploadImage: (tripId: number, file: Blob, fileName: string, onProgress?: (percent: number) => void) => {
    const form = new FormData()
    form.append('file', file, fileName)
    return api
      .post<ChatImageUploadResponse>(`/trips/${tripId}/chat-images`, form, {
        headers: { 'Content-Type': 'multipart/form-data' },
        onUploadProgress: (event) => {
          if (onProgress && event.total) onProgress(Math.round((event.loaded / event.total) * 100))
        },
      })
      .then((r) => r.data)
  },
  /** Ảnh riêng tư: tải kèm token rồi hiện bằng Blob URL, không có link công khai */
  image: (messageId: number, index: number) =>
    api.get<Blob>(`/messages/${messageId}/images/${index}`, { responseType: 'blob' }).then((r) => r.data),
  unread: (tripId: number) => api.get<UnreadCountResponse>(`/trips/${tripId}/messages/unread`).then((r) => r.data),
}
