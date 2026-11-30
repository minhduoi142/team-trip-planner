import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type InfiniteData } from '@tanstack/react-query'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { chatApi } from '@/api/chat'
import { newClientId } from '@/lib/chat'
import type { ChatEvent, MessagePageResponse, MessageResponse } from '@/types/chat'
import { useChatSocket } from './useChatSocket'
import { tripKeys } from './useTrips'

type Pages = InfiniteData<MessagePageResponse, number | undefined>

/** Tin đang gửi (chưa có id thật). */
export interface PendingMessage {
  clientId: string
  body: string
  imageKeys: string[]
  failed: boolean
}

const POLL_FALLBACK_MS = 5000
const TYPING_SHOW_MS = 5000

/** Gộp tin vào trang mới nhất (pages[0]), bỏ trùng theo id, giữ thứ tự id tăng dần. */
function upsertNewest(data: Pages | undefined, incoming: MessageResponse[]): Pages | undefined {
  if (!data || data.pages.length === 0 || incoming.length === 0) return data
  const known = new Map<number, MessageResponse>()
  for (const page of data.pages) for (const m of page.messages) known.set(m.id, m)
  const fresh = incoming.filter((m) => !known.has(m.id))
  const pages = data.pages.map((page) => ({
    ...page,
    messages: page.messages.map((m) => incoming.find((i) => i.id === m.id) ?? m),
  }))
  if (fresh.length > 0) {
    const first = pages[0]
    pages[0] = { ...first, messages: [...first.messages, ...fresh].sort((a, b) => a.id - b.id) }
  }
  return { ...data, pages }
}

/**
 * Lịch sử chat + nhận tin tức thời (docs/sdd-trip-chat.md 6.1). Trang đầu = 50 tin mới nhất, cuộn lên tải thêm.
 * Không poll khi WebSocket đang nối; rớt thì hỏi ?after= mỗi 5 giây; nối lại thì bù một lần.
 */
export function useChat(tripId: number) {
  const qc = useQueryClient()
  const key = tripKeys.chat(tripId)
  const [pending, setPending] = useState<PendingMessage[]>([])
  const [typing, setTyping] = useState<Record<number, { name: string; until: number }>>({})

  const history = useInfiniteQuery({
    queryKey: key,
    queryFn: ({ pageParam }) => chatApi.before(tripId, pageParam),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (last) => (last.hasMore ? last.messages[0]?.id : undefined),
    refetchInterval: false,
    refetchOnWindowFocus: false,
    staleTime: Infinity,
  })

  const messages = useMemo(
    () => (history.data ? [...history.data.pages].reverse().flatMap((p) => p.messages) : []),
    [history.data],
  )
  const latestId = messages.length > 0 ? messages[messages.length - 1].id : 0
  const latestIdRef = useRef(latestId)
  useEffect(() => {
    latestIdRef.current = latestId
  }, [latestId])

  const merge = useCallback(
    (incoming: MessageResponse[]) => qc.setQueryData<Pages>(key, (data) => upsertNewest(data, incoming)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [qc, tripId],
  )

  /** Bù tin mới hơn tin cuối đã có. */
  const catchUp = useCallback(async () => {
    if (!latestIdRef.current) {
      await qc.invalidateQueries({ queryKey: key, exact: true })
      return
    }
    try {
      const page = await chatApi.after(tripId, latestIdRef.current)
      merge(page.messages)
    } catch {
      // lần sau thử lại
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [qc, tripId, merge])

  const onEvent = useCallback(
    (event: ChatEvent) => {
      if (event.type === 'TYPING') {
        if (event.userId != null && event.userName) {
          const { userId, userName } = event
          setTyping((prev) => ({ ...prev, [userId]: { name: userName, until: Date.now() + TYPING_SHOW_MS } }))
        }
        return
      }
      if (!event.message) return
      const message = event.message
      if (event.type === 'NEW' && message.clientId) {
        setPending((prev) => prev.filter((p) => p.clientId !== message.clientId))
      }
      // Người gửi tin thì thôi hiện "đang gõ"
      if (event.type === 'NEW' && message.senderId != null) {
        const senderId = message.senderId
        setTyping((prev) => {
          if (!(senderId in prev)) return prev
          const next = { ...prev }
          delete next[senderId]
          return next
        })
      }
      merge([message])
    },
    [merge],
  )

  const socket = useChatSocket(tripId, onEvent, catchUp)

  // Dọn "đang gõ" hết hạn
  useEffect(() => {
    if (Object.keys(typing).length === 0) return
    const timer = window.setInterval(() => {
      const now = Date.now()
      setTyping((prev) => {
        const next = Object.fromEntries(Object.entries(prev).filter(([, v]) => v.until > now))
        return Object.keys(next).length === Object.keys(prev).length ? prev : next
      })
    }, 1000)
    return () => window.clearInterval(timer)
  }, [typing])

  // WebSocket không nối được → hỏi định kỳ
  useEffect(() => {
    if (socket.status === 'connected' || !history.isSuccess) return
    const timer = window.setInterval(() => void catchUp(), POLL_FALLBACK_MS)
    return () => window.clearInterval(timer)
  }, [socket.status, history.isSuccess, catchUp])

  const sendMutation = useMutation({
    mutationFn: ({ body, clientId, imageKeys }: { body: string; clientId: string; imageKeys: string[] }) =>
      chatApi.send(tripId, { body, clientId, imageKeys: imageKeys.length > 0 ? imageKeys : null }),
    onSuccess: (message) => {
      setPending((prev) => prev.filter((p) => p.clientId !== message.clientId))
      merge([message])
    },
    onError: (_error, { clientId }) =>
      setPending((prev) => prev.map((p) => (p.clientId === clientId ? { ...p, failed: true } : p))),
  })

  const send = useCallback(
    (body: string, imageKeys: string[] = []) => {
      const clientId = newClientId()
      setPending((prev) => [...prev, { clientId, body, imageKeys, failed: false }])
      sendMutation.mutate({ body, clientId, imageKeys })
    },
    [sendMutation],
  )

  const retry = useCallback(
    (p: PendingMessage) => {
      setPending((prev) => prev.map((x) => (x.clientId === p.clientId ? { ...x, failed: false } : x)))
      sendMutation.mutate({ body: p.body, clientId: p.clientId, imageKeys: p.imageKeys })
    },
    [sendMutation],
  )

  const discard = useCallback((clientId: string) => {
    setPending((prev) => prev.filter((p) => p.clientId !== clientId))
  }, [])

  const editMutation = useMutation({
    mutationFn: ({ id, body }: { id: number; body: string }) => chatApi.edit(id, { body }),
    onSuccess: (message) => merge([message]),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: number) => chatApi.remove(id),
    onSuccess: (message) => merge([message]),
  })

  const typingNames = Object.values(typing).map((t) => t.name)

  return {
    history,
    messages,
    latestId,
    /** Mốc đã đọc lúc mở chat (vạch "Tin chưa đọc"); trang đầu không bị markRead ghi đè nên giữ nguyên khi đọc thêm */
    initialLastReadId: history.data?.pages[0]?.lastReadId ?? 0,
    pending,
    send,
    retry,
    discard,
    edit: editMutation,
    remove: deleteMutation,
    socketStatus: socket.status,
    sendTyping: socket.sendTyping,
    typingNames,
  }
}

/** Số tin chưa đọc cho chấm trên tab (poll 60 giây khi không mở tab Chat). */
export function useChatUnread(tripId: number, enabled: boolean) {
  return useQuery({
    queryKey: tripKeys.chatUnread(tripId),
    queryFn: () => chatApi.unread(tripId),
    enabled,
    refetchInterval: 60_000,
  })
}

/** Đánh dấu đã đọc tới tin mới nhất (gọi khi tab Chat đang mở và trang đang hiển thị). */
export function useMarkChatRead(tripId: number) {
  const qc = useQueryClient()
  const sentRef = useRef(0)
  return useCallback(
    (latestId: number) => {
      if (latestId <= sentRef.current) return
      sentRef.current = latestId
      chatApi
        .markRead(tripId, latestId)
        .then((res) => qc.setQueryData(tripKeys.chatUnread(tripId), res))
        .catch(() => {
          sentRef.current = 0
        })
    },
    [qc, tripId],
  )
}

/** Ảnh trong tin: tải Blob (kèm token), giữ cache 5 phút; id tin + vị trí là bất biến. */
export function useChatImage(messageId: number, index: number) {
  return useQuery({
    queryKey: ['chat-image', messageId, index],
    queryFn: () => chatApi.image(messageId, index),
    refetchInterval: false,
    refetchOnWindowFocus: false,
    staleTime: Infinity,
    gcTime: 5 * 60_000,
    retry: 1,
  })
}
