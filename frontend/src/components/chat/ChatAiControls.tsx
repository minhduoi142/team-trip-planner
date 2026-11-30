import { Sparkles } from 'lucide-react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { DropdownMenuItem } from '@/components/ui/dropdown-menu'
import { useChatAiSettings, useUpdateChatAi } from '@/hooks/useChatSummary'
import { getErrorMessage } from '@/lib/api'
import { providerNames } from '@/lib/chat'

/**
 * Mục "Tóm tắt chat bằng AI" trong menu "⋯" của chuyến (chỉ OWNER, docs/sdd-chat-summary.md 7.3).
 * Tắt thì làm ngay; bật thì gọi {@code onRequestEnable} để mở hộp xác nhận (hộp phải nằm ngoài menu).
 */
export function ChatAiMenuItem({ tripId, onRequestEnable }: { tripId: number; onRequestEnable: () => void }) {
  const settings = useChatAiSettings(tripId)
  const update = useUpdateChatAi(tripId)
  if (!settings.data?.available) return null
  const enabled = settings.data.enabled

  return (
    <DropdownMenuItem
      disabled={update.isPending}
      onSelect={() => {
        if (!enabled) {
          onRequestEnable()
          return
        }
        update.mutate(false, {
          onSuccess: () => toast.success('Đã tắt tóm tắt chat bằng AI'),
          onError: (error) => toast.error(getErrorMessage(error)),
        })
      }}
    >
      <Sparkles />
      {enabled ? 'Tắt tóm tắt chat bằng AI' : 'Bật tóm tắt chat bằng AI'}
    </DropdownMenuItem>
  )
}

/** Hộp xác nhận bật tóm tắt AI: nói rõ dữ liệu nào được gửi đi, gửi cho ai. */
export function ChatAiEnableDialog({
  tripId,
  open,
  onOpenChange,
}: {
  tripId: number
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const settings = useChatAiSettings(tripId)
  const update = useUpdateChatAi(tripId)
  const providers = providerNames(settings.data?.providers ?? [])

  return (
    <ConfirmDialog
      open={open}
      onOpenChange={onOpenChange}
      title="Bật tóm tắt chat bằng AI?"
      description={
        <span className="grid gap-2">
          <span>
            Khi có thành viên bấm <b>Tóm tắt</b>, tên và nội dung chữ của các tin liên quan sẽ được gửi tới {providers}{' '}
            (dịch vụ AI miễn phí, máy chủ ở nước ngoài) để tạo bản tóm tắt.
          </span>
          <span>
            Số điện thoại, email và dãy số dài được ẩn trước khi gửi; ảnh và link đầy đủ không được gửi. Các dịch vụ này
            không dùng nội dung để huấn luyện AI.
          </span>
          <span>Mọi thành viên sẽ thấy tính năng đang bật. Bạn tắt lại được bất cứ lúc nào.</span>
        </span>
      }
      confirmLabel="Bật"
      pending={update.isPending}
      onConfirm={() =>
        update.mutate(true, {
          onSuccess: () => {
            onOpenChange(false)
            toast.success('Đã bật tóm tắt chat bằng AI')
          },
          onError: (error) => toast.error(getErrorMessage(error)),
        })
      }
    />
  )
}
