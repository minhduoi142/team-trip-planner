import { BellRing, X } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { useEnablePush, usePushConfig, usePushDeviceState } from '@/hooks/usePush'
import { dismissals, PUSH_INVITE_DISMISS_KEY } from '@/lib/pwa'
import { cn } from '@/lib/utils'
import { enablePushErrorMessage } from './pushMessages'

/**
 * Mời bật thông báo đúng lúc (docs/sdd-pwa-push.md §7.3): trong chuyến vừa tạo/tham gia, tab Lịch rảnh khi chưa chốt.
 * Chỉ hiện khi máy chưa hỏi quyền; nút Bật là thao tác người dùng nên được phép xin quyền. Đóng thì ẩn 30 ngày.
 */
export function PushInviteCard({ className }: { className?: string }) {
  const config = usePushConfig()
  const { state, refresh } = usePushDeviceState()
  const enable = useEnablePush()
  const [hidden, setHidden] = useState(() => dismissals.isDismissed(PUSH_INVITE_DISMISS_KEY))

  if (hidden || !config.data?.enabled || state !== 'default') return null

  const close = () => {
    dismissals.dismiss(PUSH_INVITE_DISMISS_KEY)
    setHidden(true)
  }

  return (
    <div
      className={cn(
        'relative flex flex-wrap items-center gap-x-3 gap-y-2 rounded-surface border border-border bg-card p-3 pr-11 shadow-flat',
        className,
      )}
    >
      <BellRing className="size-5 shrink-0 text-primary-strong" aria-hidden="true" />
      <p className="min-w-0 flex-1 text-sm">Nhận đếm ngược và nhắc chốt ngày trên điện thoại?</p>
      <Button
        type="button"
        size="sm"
        disabled={enable.isPending}
        onClick={() =>
          enable.mutate(undefined, {
            onSuccess: () => {
              toast.success('Đã bật thông báo trên thiết bị này')
              setHidden(true)
            },
            onError: (e) => toast.error(enablePushErrorMessage(e)),
            onSettled: () => void refresh(),
          })
        }
      >
        {enable.isPending ? 'Đang bật…' : 'Bật'}
      </Button>
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        className="absolute top-1.5 right-1.5"
        aria-label="Để sau"
        onClick={close}
      >
        <X />
      </Button>
    </div>
  )
}
