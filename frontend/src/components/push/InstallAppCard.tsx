import { CheckCircle2, Download } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { platform } from '@/lib/pwa'
import { IosInstallSteps } from './IosInstallSteps'
import { useInstallPrompt } from './useInstallPrompt'

/** Hồ sơ → Thông báo: cài app lên màn hình chính (docs/sdd-pwa-push.md §7.1). */
export function InstallAppCard() {
  const { available, standalone, install } = useInstallPrompt()
  const p = platform()

  if (standalone) {
    return (
      <p className="flex items-center gap-2 text-sm text-muted-foreground">
        <CheckCircle2 className="size-4 shrink-0 text-success" />
        Đang dùng Trip Planner như ứng dụng đã cài.
      </p>
    )
  }

  return (
    <div className="grid gap-2.5 rounded-item border border-border bg-card p-3">
      <div className="grid gap-0.5">
        <p className="text-sm font-semibold">Cài Trip Planner lên màn hình chính</p>
        <p className="text-xs text-muted-foreground">Mở nhanh như ứng dụng, không cần vào cửa hàng ứng dụng.</p>
      </div>
      {p === 'ios-safari' || p === 'ios-other' ? (
        <IosInstallSteps inSafari={p === 'ios-safari'} />
      ) : available ? (
        <Button type="button" size="sm" className="justify-self-start" onClick={() => void install()}>
          <Download />
          Cài ứng dụng
        </Button>
      ) : (
        <p className="text-xs text-muted-foreground">
          Trong Chrome/Edge: mở menu <b>⋮</b> → <b>Cài đặt ứng dụng</b> (hoặc <b>Thêm vào màn hình chính</b>).
        </p>
      )}
    </div>
  )
}
