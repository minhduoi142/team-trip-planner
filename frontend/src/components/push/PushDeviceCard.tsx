import dayjs from 'dayjs'
import { BellOff, BellRing, Send, Smartphone, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import {
  useDisablePush,
  useEnablePush,
  usePushConfig,
  usePushDevices,
  usePushDeviceState,
  useRemovePushDevice,
  useTestPush,
} from '@/hooks/usePush'
import { getErrorMessage } from '@/lib/api'
import { platform } from '@/lib/pwa'
import { thisDeviceId } from '@/lib/pushDevice'
import { IosInstallSteps } from './IosInstallSteps'
import { enablePushErrorMessage } from './pushMessages'

/** Hồ sơ → Thông báo: thông báo đẩy trên thiết bị này + các thiết bị đã bật (docs/sdd-pwa-push.md §7.3). */
export function PushDeviceCard() {
  const config = usePushConfig()
  const { state, refresh } = usePushDeviceState()
  const devices = usePushDevices(config.data?.enabled === true)
  const enable = useEnablePush()
  const disable = useDisablePush()
  const test = useTestPush()
  const remove = useRemovePushDevice()

  if (config.isPending || state === null) {
    return <Skeleton className="h-20 w-full rounded-item" />
  }
  if (!config.data?.enabled) {
    return (
      <p className="rounded-item bg-muted/60 px-3 py-2 text-sm text-muted-foreground">
        Máy chủ chưa bật thông báo đẩy lên điện thoại.
      </p>
    )
  }

  const currentId = thisDeviceId()
  const p = platform()

  return (
    <div className="grid gap-3">
      <div className="grid gap-2.5 rounded-item border border-border bg-card p-3">
        <p className="flex items-center gap-2 text-sm font-semibold">
          <Smartphone className="size-4 text-muted-foreground" aria-hidden="true" />
          Thiết bị này
        </p>
        {state === 'unsupported' && (
          <p className="text-sm text-muted-foreground">Trình duyệt này không hỗ trợ thông báo.</p>
        )}
        {state === 'needs-install' && (
          <>
            <p className="text-sm text-muted-foreground">
              Trên iPhone/iPad, chỉ Trip Planner đã thêm vào màn hình chính mới nhận được thông báo.
            </p>
            <IosInstallSteps inSafari={p === 'ios-safari'} />
          </>
        )}
        {state === 'denied' && (
          <p className="text-sm text-muted-foreground">
            Bạn đã chặn thông báo cho trang này. Bấm biểu tượng ổ khoá cạnh địa chỉ web (hoặc Cài đặt → Thông báo trên
            điện thoại) để cho phép lại, rồi quay lại đây.
          </p>
        )}
        {state === 'default' && (
          <>
            <p className="text-sm text-muted-foreground">
              Nhận đếm ngược mỗi sáng, nhắc chốt ngày và cập nhật của nhóm ngay trên màn hình khoá.
            </p>
            <Button
              type="button"
              size="sm"
              className="justify-self-start"
              disabled={enable.isPending}
              onClick={() =>
                enable.mutate(undefined, {
                  onSuccess: () => toast.success('Đã bật thông báo trên thiết bị này'),
                  onError: (e) => toast.error(enablePushErrorMessage(e)),
                  onSettled: () => void refresh(),
                })
              }
            >
              <BellRing />
              {enable.isPending ? 'Đang bật…' : 'Bật thông báo trên thiết bị này'}
            </Button>
          </>
        )}
        {state === 'subscribed' && (
          <>
            <p className="flex items-center gap-2 text-sm text-success">
              <BellRing className="size-4" aria-hidden="true" />
              Đang nhận thông báo
            </p>
            <div className="flex flex-wrap gap-2">
              <Button
                type="button"
                size="sm"
                variant="outline"
                disabled={test.isPending}
                onClick={() =>
                  test.mutate(undefined, {
                    onSuccess: (r) =>
                      r.delivered > 0
                        ? toast.success('Đã gửi thông báo thử, xem trên màn hình nhé')
                        : toast.error('Chưa gửi được tới thiết bị nào, thử tắt rồi bật lại'),
                    onError: (e) => toast.error(getErrorMessage(e)),
                  })
                }
              >
                <Send />
                {test.isPending ? 'Đang gửi…' : 'Gửi thử'}
              </Button>
              <Button
                type="button"
                size="sm"
                variant="ghost"
                disabled={disable.isPending}
                onClick={() =>
                  disable.mutate(undefined, {
                    onSuccess: () => toast.success('Đã tắt thông báo trên thiết bị này'),
                    onSettled: () => void refresh(),
                  })
                }
              >
                <BellOff />
                Tắt
              </Button>
            </div>
          </>
        )}
      </div>

      {devices.data && devices.data.length > 0 && (
        <div className="grid gap-1.5">
          <p className="text-xs font-semibold text-muted-foreground">Thiết bị đã bật ({devices.data.length})</p>
          <ul className="grid gap-1">
            {devices.data.map((device) => (
              <li
                key={device.id}
                className="flex items-center justify-between gap-2 rounded-item bg-muted/50 px-3 py-2"
              >
                <span className="grid min-w-0 gap-0.5">
                  <span className="truncate text-sm">
                    {device.deviceLabel}
                    {device.id === currentId && <span className="text-muted-foreground"> · máy này</span>}
                  </span>
                  <span className="text-xs text-muted-foreground">
                    Mở lần cuối {dayjs(device.lastSeenAt).format('DD/MM/YYYY')}
                  </span>
                </span>
                <Button
                  type="button"
                  variant="ghost"
                  size="icon-sm"
                  aria-label={`Gỡ ${device.deviceLabel}`}
                  disabled={remove.isPending}
                  onClick={() =>
                    device.id === currentId
                      ? disable.mutate(undefined, { onSettled: () => void refresh() })
                      : remove.mutate(device.id, { onError: (e) => toast.error(getErrorMessage(e)) })
                  }
                >
                  <Trash2 />
                </Button>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  )
}
