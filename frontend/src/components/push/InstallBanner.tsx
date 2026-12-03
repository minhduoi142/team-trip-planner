import { Download, X } from 'lucide-react'
import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { dismissals, INSTALL_DISMISS_KEY, isMobile, platform } from '@/lib/pwa'
import { IosInstallSteps } from './IosInstallSteps'
import { useInstallPrompt } from './useInstallPrompt'

/** Banner trên /trips cho điện thoại chưa cài app. Đóng thì ẩn 30 ngày. */
export function InstallBanner() {
  const { available, standalone, install } = useInstallPrompt()
  const [hidden, setHidden] = useState(() => dismissals.isDismissed(INSTALL_DISMISS_KEY))
  const [showSteps, setShowSteps] = useState(false)
  const p = platform()
  const ios = p === 'ios-safari' || p === 'ios-other'

  if (hidden || standalone || !isMobile() || (!ios && !available)) return null

  const close = () => {
    dismissals.dismiss(INSTALL_DISMISS_KEY)
    setHidden(true)
  }

  return (
    <section
      aria-label="Cài ứng dụng"
      className="relative grid gap-2 rounded-surface border border-border bg-card p-4 pr-12 shadow-flat"
    >
      <Button
        type="button"
        variant="ghost"
        size="icon-sm"
        className="absolute top-2 right-2"
        aria-label="Đóng"
        onClick={close}
      >
        <X />
      </Button>
      <p className="text-sm font-semibold">Cài Trip Planner lên điện thoại</p>
      <p className="text-xs text-muted-foreground">
        Mở nhanh từ màn hình chính và nhận thông báo đếm ngược mỗi sáng, kể cả khi không mở web.
      </p>
      {ios ? (
        showSteps ? (
          <IosInstallSteps inSafari={p === 'ios-safari'} />
        ) : (
          <Button
            type="button"
            size="sm"
            variant="outline"
            className="justify-self-start"
            onClick={() => setShowSteps(true)}
          >
            Xem cách cài
          </Button>
        )
      ) : (
        <Button
          type="button"
          size="sm"
          className="justify-self-start"
          onClick={() => void install().then((ok) => ok && setHidden(true))}
        >
          <Download />
          Cài ứng dụng
        </Button>
      )}
    </section>
  )
}
