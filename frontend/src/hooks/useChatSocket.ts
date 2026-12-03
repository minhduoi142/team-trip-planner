import { Client, ReconnectionTimeMode, type IMessage } from '@stomp/stompjs'
import { useCallback, useEffect, useRef, useState } from 'react'
import { CHAT_WS_URL } from '@/lib/config'
import { refreshSession } from '@/lib/session'
import { tokenStorage } from '@/lib/token'
import type { ChatEvent } from '@/types/chat'

/** connecting: đang nối; connected: nhận tin tức thời; reconnecting: rớt, đang nối lại; closed: dừng hẳn. */
export type ChatSocketStatus = 'connecting' | 'connected' | 'reconnecting' | 'closed'

/** Mã đóng riêng của backend (ChatSessionRegistry). */
const CLOSE_TOKEN_EXPIRED = 4001
const CLOSE_REMOVED = 4003
const CLOSE_LOGGED_OUT = 4004
const TYPING_THROTTLE_MS = 2000
/**
 * Ẩn app/tab quá lâu thì đóng kết nối (docs/sdd-pwa-push.md §7.5): server chỉ bỏ qua thông báo đẩy cho người đang
 * mở phòng chat, nên người đã chuyển sang app khác vẫn nhận được thông báo. Hiện lại thì nối lại và lấy bù tin.
 */
const HIDDEN_DISCONNECT_MS = 20_000
/** Token còn ít hơn khoảng này thì làm mới trước khi kết nối. */
const TOKEN_MIN_LIFE_MS = 30_000

/** Hạn của access token (đọc phần payload JWT, không kiểm chữ ký: chỉ để quyết định có làm mới trước không). */
function tokenExpiresAt(token: string): number | null {
  try {
    const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')))
    return typeof payload.exp === 'number' ? payload.exp * 1000 : null
  } catch {
    return null
  }
}

async function freshToken(): Promise<string> {
  const current = tokenStorage.get()
  const exp = current ? tokenExpiresAt(current) : null
  if (current && exp && exp - Date.now() > TOKEN_MIN_LIFE_MS) return current
  return (await refreshSession()).accessToken
}

/**
 * Một kết nối STOMP cho tab Chat đang mở (docs/sdd-trip-chat.md 6.1). Token gửi trong khung CONNECT (trình duyệt
 * không gắn được header Authorization vào WebSocket). Server đóng vì token hết hạn → làm mới rồi nối lại; bị loại khỏi
 * nhóm / đăng xuất → dừng hẳn. Rớt mạng → nối lại, giãn cách 1s → 30s.
 */
export function useChatSocket(tripId: number, onEvent: (event: ChatEvent) => void, onReconnect: () => void) {
  const [status, setStatus] = useState<ChatSocketStatus>('connecting')
  const clientRef = useRef<Client | null>(null)
  const lastTypingRef = useRef(0)
  // Giữ callback mới nhất mà không phải tạo lại kết nối
  const onEventRef = useRef(onEvent)
  const onReconnectRef = useRef(onReconnect)
  useEffect(() => {
    onEventRef.current = onEvent
    onReconnectRef.current = onReconnect
  })

  useEffect(() => {
    let connectedOnce = false
    let stopped = false
    const client = new Client({
      brokerURL: CHAT_WS_URL,
      reconnectDelay: 1000,
      maxReconnectDelay: 30_000,
      reconnectTimeMode: ReconnectionTimeMode.EXPONENTIAL,
      heartbeatIncoming: 25_000,
      heartbeatOutgoing: 25_000,
      beforeConnect: async () => {
        try {
          client.connectHeaders = { Authorization: `Bearer ${await freshToken()}` }
        } catch {
          // Không làm mới được phiên (đã đăng xuất): dừng, REST sẽ trả 401 và AuthProvider xử lý
          stopped = true
          setStatus('closed')
          void client.deactivate()
        }
      },
      onConnect: () => {
        setStatus('connected')
        client.subscribe(`/topic/trips/${tripId}/chat`, (frame: IMessage) => {
          try {
            onEventRef.current(JSON.parse(frame.body) as ChatEvent)
          } catch {
            // khung lạ: bỏ qua
          }
        })
        // Lần nối lại: bù tin bị lỡ trong lúc rớt
        if (connectedOnce) onReconnectRef.current()
        connectedOnce = true
      },
      onStompError: () => {
        // Server từ chối (không thuộc chuyến / quá số kết nối): không nối lại vòng vòng, dùng REST
        stopped = true
        setStatus('closed')
        void client.deactivate()
      },
      onWebSocketClose: (event: CloseEvent) => {
        if (stopped) return
        if (event.code === CLOSE_REMOVED || event.code === CLOSE_LOGGED_OUT) {
          stopped = true
          setStatus('closed')
          void client.deactivate()
          return
        }
        // 4001 (token hết hạn) và rớt mạng: beforeConnect sẽ làm mới token rồi nối lại
        setStatus(event.code === CLOSE_TOKEN_EXPIRED ? 'connecting' : 'reconnecting')
      },
    })
    clientRef.current = client
    client.activate()

    let paused = false
    let hiddenTimer: ReturnType<typeof setTimeout> | undefined
    const onVisibility = () => {
      if (stopped) return
      if (document.visibilityState === 'hidden') {
        hiddenTimer = setTimeout(() => {
          if (stopped || document.visibilityState !== 'hidden') return
          paused = true
          void client.deactivate()
        }, HIDDEN_DISCONNECT_MS)
        return
      }
      clearTimeout(hiddenTimer)
      if (paused) {
        paused = false
        // connectedOnce = true nên onConnect sẽ gọi onReconnect để lấy bù tin trong lúc ẩn
        setStatus('connecting')
        client.activate()
      }
    }
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      stopped = true
      clearTimeout(hiddenTimer)
      document.removeEventListener('visibilitychange', onVisibility)
      clientRef.current = null
      void client.deactivate()
    }
  }, [tripId])

  /** Báo "đang gõ" (tối đa 1 lần / 2 giây, server cũng giới hạn). */
  const sendTyping = useCallback(() => {
    const client = clientRef.current
    const now = Date.now()
    if (!client?.connected || now - lastTypingRef.current < TYPING_THROTTLE_MS) return
    lastTypingRef.current = now
    client.publish({ destination: `/app/trips/${tripId}/typing`, body: '{}' })
  }, [tripId])

  return { status, sendTyping }
}
