import { Share, SquarePlus, Smartphone } from 'lucide-react'

/** Hướng dẫn 3 bước thêm Trip Planner vào màn hình chính trên iPhone/iPad (iOS chỉ cho app đã cài nhận thông báo). */
export function IosInstallSteps({ inSafari }: { inSafari: boolean }) {
  return (
    <div className="grid gap-2">
      {!inSafari && (
        <p className="rounded-item bg-warning-soft px-3 py-2 text-xs text-warning-soft-foreground">
          Mở trang này bằng <b>Safari</b> để thêm vào màn hình chính.
        </p>
      )}
      <ol className="grid gap-2 text-sm">
        <Step n={1} icon={Share}>
          Bấm nút <b>Chia sẻ</b> ở thanh dưới (hoặc trên) của Safari
        </Step>
        <Step n={2} icon={SquarePlus}>
          Chọn <b>Thêm vào MH chính</b> (kéo xuống nếu chưa thấy)
        </Step>
        <Step n={3} icon={Smartphone}>
          Mở <b>Trip Planner</b> từ màn hình chính rồi bật thông báo
        </Step>
      </ol>
      <p className="text-xs text-muted-foreground">Cần iOS 16.4 trở lên để nhận thông báo.</p>
    </div>
  )
}

function Step({ n, icon: Icon, children }: { n: number; icon: typeof Share; children: React.ReactNode }) {
  return (
    <li className="flex items-start gap-2.5">
      <span className="flex size-6 shrink-0 items-center justify-center rounded-full bg-primary/15 text-xs font-bold text-primary-strong">
        {n}
      </span>
      <span className="flex min-w-0 items-start gap-1.5 pt-0.5">
        <Icon className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
        <span className="min-w-0">{children}</span>
      </span>
    </li>
  )
}
