import dayjs from 'dayjs'
import type { MessageResponse } from '@/types/chat'

/** Cùng giá trị app.chat.edit-window-minutes ở backend (mặc định 15). */
export const EDIT_WINDOW_MS = 15 * 60_000
/** Các tin liền nhau của cùng người trong khoảng này được gộp (ẩn avatar/tên lặp lại). */
export const GROUP_GAP_MS = 5 * 60_000

/**
 * Quyền trên một tin: sự kiện WebSocket luôn có mine/canEdit/canDelete = false (một sự kiện cho cả phòng), nên FE
 * tự tính lại cho mọi tin từ senderId + vai trò của mình. Server vẫn kiểm lại khi gọi API.
 */
export function messagePermissions(m: MessageResponse, myUserId: number, isOwner: boolean, now = Date.now()) {
  const mine = m.senderId === myUserId
  const canEdit = mine && !m.deleted && m.body !== null && now - new Date(m.createdAt).getTime() < EDIT_WINDOW_MS
  const canDelete = !m.deleted && (mine || isOwner)
  return { mine, canEdit, canDelete }
}

/** Tin này có nối tiếp tin trước (cùng người, cách nhau < 5 phút, cùng ngày) không. */
export function continuesPrevious(prev: MessageResponse | undefined, m: MessageResponse): boolean {
  if (!prev || prev.senderId === null || prev.senderId !== m.senderId) return false
  const gap = new Date(m.createdAt).getTime() - new Date(prev.createdAt).getTime()
  return gap >= 0 && gap < GROUP_GAP_MS && dayjs(prev.createdAt).isSame(m.createdAt, 'day')
}

/** Nhãn vạch ngăn theo ngày: "Hôm nay", "Hôm qua", "T7 29/11", khác năm thì kèm năm. */
export function dayLabel(iso: string, now = dayjs()): string {
  const d = dayjs(iso)
  if (d.isSame(now, 'day')) return 'Hôm nay'
  if (d.isSame(now.subtract(1, 'day'), 'day')) return 'Hôm qua'
  const weekday = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'][d.day()]
  return d.isSame(now, 'year') ? `${weekday} ${d.format('DD/MM')}` : d.format('DD/MM/YYYY')
}

export function timeLabel(iso: string): string {
  return dayjs(iso).format('HH:mm')
}

export type TextPart = { type: 'text'; value: string } | { type: 'link'; value: string; href: string }

/** Chỉ nhận http(s); bỏ dấu câu dính cuối link ("xem https://a.b/c." → link không kèm dấu chấm). */
const URL_RE = /https?:\/\/[^\s<>"']+/gi
const TRAILING = /[.,!?;:)\]}'"]+$/

/** Tách chữ thuần thành đoạn chữ / link để render bằng React (không dùng HTML). */
export function linkify(text: string): TextPart[] {
  const parts: TextPart[] = []
  let last = 0
  for (const match of text.matchAll(URL_RE)) {
    const start = match.index ?? 0
    let url = match[0]
    const trailing = url.match(TRAILING)?.[0] ?? ''
    if (trailing) url = url.slice(0, url.length - trailing.length)
    if (start > last) parts.push({ type: 'text', value: text.slice(last, start) })
    try {
      const parsed = new URL(url)
      if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
        parts.push({ type: 'link', value: url, href: parsed.href })
      } else {
        parts.push({ type: 'text', value: url })
      }
    } catch {
      parts.push({ type: 'text', value: url })
    }
    last = start + url.length
  }
  if (last < text.length) parts.push({ type: 'text', value: text.slice(last) })
  return parts
}

/** UUID cho clientId (trình duyệt cũ không có randomUUID thì tự sinh). */
export function newClientId(): string {
  if (typeof crypto !== 'undefined' && 'randomUUID' in crypto) return crypto.randomUUID()
  return `c-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/** "Groq hoặc Cloudflare Workers AI" từ danh sách nhà cung cấp. */
export function providerNames(providers: string[]): string {
  if (providers.length === 0) return 'dịch vụ AI'
  if (providers.length === 1) return providers[0]
  return `${providers.slice(0, -1).join(', ')} hoặc ${providers[providers.length - 1]}`
}
