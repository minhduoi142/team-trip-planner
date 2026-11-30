import { ArrowDown, Loader2, MessagesSquare, WifiOff } from 'lucide-react'
import { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { EmptyState, TabErrorState } from '@/components/common/states'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import { useChat, useMarkChatRead } from '@/hooks/useChat'
import { getErrorMessage } from '@/lib/api'
import { continuesPrevious, dayLabel, messagePermissions } from '@/lib/chat'
import { ChatComposer } from './ChatComposer'
import { MessageBubble, PendingBubble } from './MessageBubble'

/** Cách đáy dưới mức này thì coi như đang ở cuối (tự cuộn khi có tin mới, đánh dấu đã đọc). */
const NEAR_BOTTOM_PX = 120
/** Cách đỉnh dưới mức này thì tải trang cũ hơn. */
const NEAR_TOP_PX = 80

interface ChatTabProps {
  tripId: number
  myUserId: number
  isOwner: boolean
}

/** Tab Chat của chuyến (docs/sdd-trip-chat.md 6). Chỉ mount khi tab đang mở → chỉ 1 kết nối WebSocket. */
export function ChatTab({ tripId, myUserId, isOwner }: ChatTabProps) {
  const chat = useChat(tripId)
  const markRead = useMarkChatRead(tripId)
  const listRef = useRef<HTMLDivElement>(null)
  const [atBottom, setAtBottom] = useState(true)
  /** Tin cuối đã thấy lúc rời khỏi đáy: đếm số tin mới cho nút nổi */
  const [seenUpTo, setSeenUpTo] = useState(0)
  const [editing, setEditing] = useState<{ id: number; body: string } | null>(null)
  const [deleteId, setDeleteId] = useState<number | null>(null)
  const [visible, setVisible] = useState(() => document.visibilityState === 'visible')
  // Đồng hồ cho cửa sổ sửa 15 phút: cập nhật mỗi 30 giây là đủ (server vẫn kiểm lại)
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 30_000)
    return () => window.clearInterval(timer)
  }, [])

  const { messages, pending, latestId, history } = chat
  const firstId = messages[0]?.id ?? 0
  const lastMessage = messages[messages.length - 1]

  // ----- Cuộn -----
  const scrollToBottom = useCallback((smooth = false) => {
    const el = listRef.current
    if (el) el.scrollTo({ top: el.scrollHeight, behavior: smooth ? 'smooth' : 'auto' })
  }, [])

  // Tải trang cũ (thêm vào ĐẦU danh sách) → giữ nguyên vị trí đang đọc
  const prevRef = useRef({ firstId: 0, scrollHeight: 0, latestId: 0, pending: 0 })
  useLayoutEffect(() => {
    const el = listRef.current
    if (!el) return
    const prev = prevRef.current
    if (prev.firstId === 0 && firstId !== 0) {
      // Lần tải đầu: tới vạch "Tin chưa đọc" nếu có, không thì xuống cuối
      const divider = el.querySelector<HTMLElement>('[data-unread-divider]')
      el.scrollTop = divider ? Math.max(0, divider.offsetTop - 16) : el.scrollHeight
    } else if (firstId !== 0 && firstId < prev.firstId) {
      el.scrollTop += el.scrollHeight - prev.scrollHeight
    } else if (latestId > prev.latestId || pending.length > prev.pending) {
      // Tin mới: tự cuộn nếu đang ở cuối hoặc chính mình vừa gửi
      const mineJustSent = pending.length > prev.pending || lastMessage?.senderId === myUserId
      if (atBottom || mineJustSent) el.scrollTop = el.scrollHeight
    }
    prevRef.current = { firstId, scrollHeight: el.scrollHeight, latestId, pending: pending.length }
  }, [firstId, latestId, pending.length, atBottom, lastMessage?.senderId, myUserId])

  const { hasNextPage, isFetchingNextPage, fetchNextPage } = history
  const onScroll = () => {
    const el = listRef.current
    if (!el) return
    const bottom = el.scrollHeight - el.scrollTop - el.clientHeight < NEAR_BOTTOM_PX
    if (bottom !== atBottom) {
      if (!bottom) setSeenUpTo(latestId)
      setAtBottom(bottom)
    }
    if (el.scrollTop < NEAR_TOP_PX && hasNextPage && !isFetchingNextPage) void fetchNextPage()
  }

  // ----- Đã đọc: tab đang hiển thị + đang ở cuối -----
  useEffect(() => {
    const onVisibility = () => setVisible(document.visibilityState === 'visible')
    document.addEventListener('visibilitychange', onVisibility)
    return () => document.removeEventListener('visibilitychange', onVisibility)
  }, [])
  useEffect(() => {
    if (latestId > 0 && visible && atBottom) markRead(latestId)
  }, [latestId, visible, atBottom, markRead])

  // ----- Gửi / sửa / xóa -----
  const submit = async (body: string, imageKeys: string[]) => {
    if (editing) {
      try {
        await chat.edit.mutateAsync({ id: editing.id, body })
        setEditing(null)
      } catch (error) {
        toast.error(getErrorMessage(error))
        throw error
      }
      return
    }
    chat.send(body, imageKeys)
  }

  const confirmDelete = () => {
    if (deleteId === null) return
    chat.remove.mutate(deleteId, {
      onSuccess: () => {
        setDeleteId(null)
        if (editing?.id === deleteId) setEditing(null)
      },
      onError: (error) => toast.error(getErrorMessage(error)),
    })
  }

  // ----- Hiển thị -----
  const readMark = chat.initialLastReadId
  const unseen = atBottom ? 0 : messages.filter((m) => m.id > seenUpTo && m.senderId !== myUserId).length
  const firstUnreadIndex = messages.findIndex((m) => m.id > readMark && m.senderId !== myUserId && !m.deleted)
  let body
  if (history.isPending) {
    body = (
      <div className="grid gap-3 p-4" aria-busy="true">
        <Skeleton className="h-10 w-2/3" />
        <Skeleton className="ml-auto h-10 w-1/2" />
        <Skeleton className="h-16 w-3/4" />
      </div>
    )
  } else if (history.isError) {
    body = (
      <div className="p-4">
        <TabErrorState error={history.error} onRetry={() => void history.refetch()} />
      </div>
    )
  } else if (messages.length === 0 && pending.length === 0) {
    body = (
      <div className="grid h-full place-items-center p-4">
        <EmptyState
          icon={MessagesSquare}
          title="Chưa có tin nhắn"
          description="Nhắn gì đó cho cả nhóm: giờ tập trung, ai mang gì, chỗ ăn tối…"
          className="border-none bg-transparent"
        />
      </div>
    )
  } else {
    body = (
      <div className="px-3 pt-2 pb-3 sm:px-4">
        {hasNextPage ? (
          <div className="flex justify-center py-2">
            <Button variant="ghost" size="sm" disabled={isFetchingNextPage} onClick={() => void fetchNextPage()}>
              {isFetchingNextPage && <Loader2 className="animate-spin" />}
              Xem tin cũ hơn
            </Button>
          </div>
        ) : (
          <p className="py-3 text-center text-2xs text-muted-foreground">Đầu cuộc trò chuyện</p>
        )}
        {messages.map((m, i) => {
          const prev = messages[i - 1]
          const newDay = !prev || dayLabel(prev.createdAt) !== dayLabel(m.createdAt)
          const perms = messagePermissions(m, myUserId, isOwner, now)
          return (
            <Fragment key={m.id}>
              {newDay && (
                <div className="my-3 flex justify-center">
                  <span className="rounded-full bg-muted px-3 py-0.5 text-2xs font-medium text-muted-foreground">
                    {dayLabel(m.createdAt)}
                  </span>
                </div>
              )}
              {i === firstUnreadIndex && (
                <div
                  className="my-3 flex items-center gap-2 text-2xs font-semibold text-primary-strong"
                  role="separator"
                >
                  <span className="h-px flex-1 bg-primary/40" />
                  Tin chưa đọc
                  <span className="h-px flex-1 bg-primary/40" />
                </div>
              )}
              <MessageBubble
                message={m}
                {...perms}
                continued={!newDay && i !== firstUnreadIndex && continuesPrevious(prev, m)}
                onEdit={() => m.body && setEditing({ id: m.id, body: m.body })}
                onDelete={() => setDeleteId(m.id)}
              />
            </Fragment>
          )
        })}
        {pending.map((p) => (
          <PendingBubble
            key={p.clientId}
            pending={p}
            onRetry={() => chat.retry(p)}
            onDiscard={() => chat.discard(p.clientId)}
          />
        ))}
      </div>
    )
  }

  const typing = chat.typingNames
  return (
    <div className="flex h-[calc(100dvh-12rem)] min-h-96 flex-col overflow-hidden rounded-surface border border-border/60 bg-background/90 shadow-flat">
      {chat.socketStatus !== 'connected' && chat.socketStatus !== 'connecting' && (
        <div className="flex items-center gap-2 border-b border-border/60 bg-warning-soft px-3 py-1.5 text-xs text-warning-foreground">
          <WifiOff className="size-3.5 shrink-0" aria-hidden="true" />
          {chat.socketStatus === 'reconnecting'
            ? 'Mất kết nối, đang nối lại…'
            : 'Không nhận được tin tức thời: tự cập nhật mỗi 5 giây'}
        </div>
      )}
      <div className="relative min-h-0 flex-1">
        <div
          ref={listRef}
          onScroll={onScroll}
          className="h-full overflow-y-auto overscroll-contain"
          role="log"
          aria-live="polite"
          aria-label="Tin nhắn của nhóm"
        >
          {body}
        </div>
        {!atBottom && (
          <Button
            size="sm"
            variant="secondary"
            className="absolute right-3 bottom-3 rounded-full shadow-raised"
            onClick={() => scrollToBottom(true)}
          >
            <ArrowDown /> {unseen > 0 ? `${unseen} tin mới` : 'Tin mới nhất'}
          </Button>
        )}
      </div>
      <div className="h-5 px-4 text-2xs text-muted-foreground" aria-live="polite">
        {typing.length > 0 &&
          (typing.length === 1
            ? `${typing[0]} đang soạn tin…`
            : `${typing.slice(0, 2).join(', ')}${typing.length > 2 ? ' và người khác' : ''} đang soạn tin…`)}
      </div>
      <ChatComposer
        tripId={tripId}
        editing={editing}
        onCancelEdit={() => setEditing(null)}
        onSubmit={submit}
        onTyping={chat.sendTyping}
        submitting={chat.edit.isPending}
      />
      <ConfirmDialog
        open={deleteId !== null}
        onOpenChange={(open) => !open && setDeleteId(null)}
        title="Xóa tin nhắn?"
        description="Nội dung bị xóa hẳn với mọi người, chỉ còn dòng “Tin nhắn đã bị xóa”."
        confirmLabel="Xóa"
        destructive
        pending={chat.remove.isPending}
        onConfirm={confirmDelete}
      />
    </div>
  )
}
