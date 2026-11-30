import { AlertCircle, Copy, Pencil, RotateCw, Trash2, X } from 'lucide-react'
import { RowMenuButton } from '@/components/common/layout'
import { UserAvatar } from '@/components/UserAvatar'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import type { PendingMessage } from '@/hooks/useChat'
import { ChatImages } from './ChatImages'
import { LinkPreviewCard } from './LinkPreviewCard'
import { linkify, timeLabel } from '@/lib/chat'
import { cn } from '@/lib/utils'
import type { MessageResponse } from '@/types/chat'

/** Chữ thuần + link bấm được (render bằng React, không bao giờ dùng HTML từ server). */
function MessageText({ text }: { text: string }) {
  return (
    <p className="whitespace-pre-wrap break-words">
      {linkify(text).map((part, i) =>
        part.type === 'link' ? (
          <a
            key={i}
            href={part.href}
            target="_blank"
            rel="noopener noreferrer nofollow"
            className="font-medium text-primary-strong underline underline-offset-2 break-all"
          >
            {part.value}
          </a>
        ) : (
          <span key={i}>{part.value}</span>
        ),
      )}
    </p>
  )
}

interface MessageBubbleProps {
  message: MessageResponse
  mine: boolean
  canEdit: boolean
  canDelete: boolean
  /** Tin nối tiếp của cùng người: ẩn avatar + tên */
  continued: boolean
  onEdit: () => void
  onDelete: () => void
}

export function MessageBubble({ message, mine, canEdit, canDelete, continued, onEdit, onDelete }: MessageBubbleProps) {
  const copy = () => {
    if (message.body) void navigator.clipboard?.writeText(message.body)
  }
  const hasMenu = !message.deleted

  return (
    <div
      data-message-id={message.id}
      className={cn(
        'group flex items-start gap-2 rounded-item transition-colors duration-500',
        mine && 'flex-row-reverse',
        continued ? 'mt-0.5' : 'mt-3',
      )}
    >
      {!mine && (
        <div className="w-8 shrink-0 pt-5">
          {!continued && (
            <UserAvatar
              userId={message.senderId ?? 0}
              name={message.senderName}
              avatarUrl={message.senderAvatarUrl}
              size="sm"
            />
          )}
        </div>
      )}
      <div className={cn('flex min-w-0 max-w-[80%] flex-col', mine ? 'items-end' : 'items-start')}>
        {!mine && !continued && (
          <span className="mb-0.5 px-1 text-xs font-medium text-muted-foreground">
            {message.senderName}
            {message.senderLeft && <span className="font-normal"> · đã rời nhóm</span>}
          </span>
        )}
        <div className={cn('flex max-w-full items-center gap-1', mine && 'flex-row-reverse')}>
          <div className={cn('flex min-w-0 flex-col gap-1', mine ? 'items-end' : 'items-start')}>
            {!message.deleted && <ChatImages messageId={message.id} images={message.images} />}
            {(message.deleted || message.body !== null) && (
              <div
                className={cn(
                  'min-w-0 rounded-item px-3 py-2 text-sm leading-relaxed',
                  message.deleted
                    ? 'border border-dashed border-border bg-transparent italic text-muted-foreground'
                    : mine
                      ? 'bg-primary/20 text-foreground'
                      : 'border border-border/60 bg-card text-foreground',
                )}
              >
                {message.deleted || message.body === null ? (
                  <p>Tin nhắn đã bị xóa</p>
                ) : (
                  <MessageText text={message.body} />
                )}
              </div>
            )}
            {!message.deleted && message.link && <LinkPreviewCard link={message.link} mine={mine} />}
          </div>
          {hasMenu && (
            <DropdownMenu>
              <DropdownMenuTrigger asChild>
                <RowMenuButton
                  label="Tùy chọn tin nhắn"
                  className="opacity-60 transition-opacity group-hover:opacity-100 focus-visible:opacity-100"
                />
              </DropdownMenuTrigger>
              <DropdownMenuContent align={mine ? 'end' : 'start'}>
                <DropdownMenuItem onSelect={copy}>
                  <Copy /> Sao chép
                </DropdownMenuItem>
                {canEdit && (
                  <DropdownMenuItem onSelect={onEdit}>
                    <Pencil /> Sửa
                  </DropdownMenuItem>
                )}
                {canDelete && (
                  <DropdownMenuItem variant="destructive" onSelect={onDelete}>
                    <Trash2 /> Xóa
                  </DropdownMenuItem>
                )}
              </DropdownMenuContent>
            </DropdownMenu>
          )}
        </div>
        <span className="mt-0.5 px-1 text-2xs text-muted-foreground">
          {timeLabel(message.createdAt)}
          {message.editedAt && !message.deleted && ' · đã sửa'}
        </span>
      </div>
    </div>
  )
}

/** Tin đang gửi / gửi lỗi (chưa có id thật). */
export function PendingBubble({
  pending,
  onRetry,
  onDiscard,
}: {
  pending: PendingMessage
  onRetry: () => void
  onDiscard: () => void
}) {
  return (
    <div className="mt-0.5 flex flex-col items-end">
      <div
        className={cn(
          'max-w-[80%] rounded-item px-3 py-2 text-sm leading-relaxed',
          pending.failed ? 'border border-destructive/40 bg-destructive/5' : 'bg-primary/20 opacity-60',
        )}
      >
        {pending.body ? <MessageText text={pending.body} /> : null}
        {pending.imageKeys.length > 0 && (
          <p className="text-xs text-muted-foreground">Kèm {pending.imageKeys.length} ảnh</p>
        )}
      </div>
      {pending.failed ? (
        <div className="mt-0.5 flex items-center gap-1 text-2xs text-destructive">
          <AlertCircle className="size-3" aria-hidden="true" />
          Chưa gửi được
          <Button variant="ghost" size="xs" className="relative touch-target h-6 px-1.5" onClick={onRetry}>
            <RotateCw /> Thử lại
          </Button>
          <Button variant="ghost" size="xs" className="relative touch-target h-6 px-1.5" onClick={onDiscard}>
            <X /> Bỏ
          </Button>
        </div>
      ) : (
        <span className="mt-0.5 px-1 text-2xs text-muted-foreground">Đang gửi…</span>
      )}
    </div>
  )
}
