import type { IsoInstant } from './api'

/** com.tripplanner.chat.dto.ChatDtos.SendMessageRequest */
export interface SendMessageRequest {
  body: string
  /** UUID do client sinh, server trả lại để thay bong bóng "đang gửi" */
  clientId: string | null
  /** 0..4 key từ POST /trips/{tripId}/chat-images */
  imageKeys: string[] | null
}

/** com.tripplanner.chat.dto.ChatDtos.EditMessageRequest */
export interface EditMessageRequest {
  body: string
}

/** com.tripplanner.chat.dto.ChatDtos.MarkChatReadRequest */
export interface MarkChatReadRequest {
  lastReadId: number
}

/** com.tripplanner.chat.dto.ChatDtos.ChatImageUploadResponse */
export interface ChatImageUploadResponse {
  imageKey: string
  width: number | null
  height: number | null
}

/** com.tripplanner.chat.dto.ChatDtos.ChatImageResponse: tải qua GET /messages/{id}/images/{index} (Blob) */
export interface ChatImageResponse {
  index: number
  width: number | null
  height: number | null
}

/**
 * com.tripplanner.chat.dto.ChatDtos.LinkPreviewResponse. imageUrl: YouTube hiện thẳng i.ytimg.com, trang khác là
 * thumbnail đã lưu ở bucket công khai. Chỉ có khi status = OK.
 */
export interface LinkPreviewResponse {
  url: string
  status: 'PENDING' | 'OK' | 'EMPTY' | 'FAILED'
  siteName: string | null
  title: string | null
  description: string | null
  imageUrl: string | null
}

/**
 * com.tripplanner.chat.dto.ChatDtos.MessageResponse. mine/canEdit/canDelete luôn false trong sự kiện WebSocket
 * (một sự kiện cho cả phòng): FE tự tính lại bằng lib/chat.ts.
 */
export interface MessageResponse {
  id: number
  /** null nếu tài khoản người gửi đã bị xóa */
  senderId: number | null
  senderName: string
  senderAvatarUrl: string | null
  senderLeft: boolean
  /** null nếu đã xóa */
  body: string | null
  createdAt: IsoInstant
  editedAt: IsoInstant | null
  deleted: boolean
  mine: boolean
  canEdit: boolean
  canDelete: boolean
  clientId: string | null
  images: ChatImageResponse[]
  link: LinkPreviewResponse | null
}

/** com.tripplanner.chat.dto.ChatDtos.MessagePageResponse: messages theo id tăng dần */
export interface MessagePageResponse {
  messages: MessageResponse[]
  hasMore: boolean
  lastReadId: number
  unreadCount: number
}

/** com.tripplanner.chat.dto.ChatDtos.UnreadCountResponse */
export interface UnreadCountResponse {
  unreadCount: number
}

/** com.tripplanner.chat.dto.ChatDtos.ChatEvent */
export type ChatEventType = 'NEW' | 'EDITED' | 'DELETED' | 'PREVIEW' | 'TYPING'

export interface ChatEvent {
  type: ChatEventType
  message: MessageResponse | null
  userId: number | null
  userName: string | null
}
