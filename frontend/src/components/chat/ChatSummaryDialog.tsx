import { CircleCheck, CircleQuestionMark, ListTodo, type LucideIcon, Sparkles } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Skeleton } from '@/components/ui/skeleton'
import { getErrorCode, getErrorMessage } from '@/lib/api'
import type { ChatSummaryResponse, SummaryItemResponse } from '@/types/chatSummary'

interface ChatSummaryDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Số tin đang tóm (để hiện "Đang đọc N tin…"), null nếu chưa biết */
  pendingCount: number | null
  isPending: boolean
  data: ChatSummaryResponse | undefined
  error: unknown
  onRetry: () => void
  /** Bấm một dòng: đóng hộp và cuộn tới tin gốc */
  onJump: (messageId: number) => void
}

const SECTIONS: {
  key: 'decisions' | 'openQuestions' | 'actionItems' | 'highlights'
  title: string
  icon: LucideIcon
}[] = [
  { key: 'decisions', title: 'Đã chốt', icon: CircleCheck },
  { key: 'openQuestions', title: 'Còn bỏ ngỏ', icon: CircleQuestionMark },
  { key: 'actionItems', title: 'Việc cần làm', icon: ListTodo },
  { key: 'highlights', title: 'Đáng chú ý', icon: Sparkles },
]

function time(iso: string) {
  return new Date(iso).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' })
}

/**
 * Bản tóm tắt chat (docs/sdd-chat-summary.md 7.4). Mọi chữ do AI viết chỉ hiện dạng chữ thuần (React tự escape,
 * không render markdown/HTML, không biến URL thành link).
 */
export function ChatSummaryDialog({
  open,
  onOpenChange,
  pendingCount,
  isPending,
  data,
  error,
  onRetry,
  onJump,
}: ChatSummaryDialogProps) {
  let content
  if (isPending) {
    content = (
      <div className="grid gap-3" aria-busy="true">
        <p className="text-sm text-muted-foreground">
          {pendingCount ? `Đang đọc ${pendingCount} tin…` : 'Đang đọc tin nhắn…'}
        </p>
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-16 w-full" />
        <Skeleton className="h-16 w-5/6" />
      </div>
    )
  } else if (error) {
    const code = getErrorCode(error)
    content = (
      <div className="grid gap-3">
        <p className="text-sm">{getErrorMessage(error)}</p>
        {(code === 'AI_UNAVAILABLE' || code === undefined) && (
          <Button variant="outline" className="justify-self-start" onClick={onRetry}>
            Thử lại
          </Button>
        )}
      </div>
    )
  } else if (data) {
    content = (
      <div className="grid gap-4">
        {data.overview && <p className="text-sm leading-relaxed">{data.overview}</p>}
        {SECTIONS.map(({ key, title, icon: Icon }) =>
          data[key].length === 0 ? null : (
            <section key={key} className="grid gap-1.5">
              <h3 className="flex items-center gap-1.5 text-sm font-semibold">
                <Icon className="size-4 text-primary-strong" aria-hidden="true" />
                {title}
              </h3>
              <ul className="grid gap-1">
                {data[key].map((item, i) => (
                  <SummaryRow key={i} item={item} onJump={onJump} />
                ))}
              </ul>
            </section>
          ),
        )}
        <div className="grid gap-0.5 border-t border-border/60 pt-3 text-2xs text-muted-foreground">
          <span>
            Tóm tắt {data.messageCount} tin{data.truncated ? ' (chỉ phần gần nhất)' : ''}
            {data.cached ? ` · tạo lúc ${time(data.generatedAt)}` : ''}
          </span>
          <span>Bởi {data.providerLabel} · AI có thể tóm sai, bấm vào từng dòng để xem tin gốc.</span>
        </div>
      </div>
    )
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <Sparkles className="size-5 text-primary-strong" aria-hidden="true" />
            Tóm tắt chat
          </DialogTitle>
          <DialogDescription>
            {data?.scope === 'LAST_24H' ? 'Các tin trong 24 giờ qua' : 'Các tin bạn chưa đọc'}
          </DialogDescription>
        </DialogHeader>
        {content}
      </DialogContent>
    </Dialog>
  )
}

function SummaryRow({ item, onJump }: { item: SummaryItemResponse; onJump: (id: number) => void }) {
  const inner = (
    <>
      <span className="min-w-0 flex-1">{item.text}</span>
      {item.person && (
        <span className="shrink-0 rounded-full bg-muted px-2 py-0.5 text-2xs font-medium text-muted-foreground">
          {item.person}
        </span>
      )}
    </>
  )
  if (item.refs.length === 0) {
    return <li className="flex items-start gap-2 px-2 py-1.5 text-sm">{inner}</li>
  }
  return (
    <li>
      <button
        type="button"
        className="flex w-full items-start gap-2 rounded-item px-2 py-1.5 text-left text-sm transition-colors hover:bg-muted focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
        onClick={() => onJump(item.refs[0])}
        title="Xem tin gốc"
      >
        {inner}
      </button>
    </li>
  )
}
