import { ChevronDown } from 'lucide-react'

/** Android: một số hãng tắt Chrome chạy nền để tiết kiệm pin → thông báo tới muộn hoặc không tới. */
export function BatteryTips() {
  return (
    <details className="group rounded-item bg-muted/50 px-3 py-2 text-sm">
      <summary className="flex cursor-pointer list-none items-center justify-between gap-2 font-medium">
        Android không nhận thông báo?
        <ChevronDown className="size-4 transition-transform group-open:rotate-180" aria-hidden="true" />
      </summary>
      <ul className="mt-2 grid list-disc gap-1.5 pl-5 text-xs text-muted-foreground">
        <li>
          <b>Xiaomi / Redmi / POCO:</b> Cài đặt → Ứng dụng → Chrome → bật <b>Tự khởi chạy</b>, Tiết kiệm pin chọn{' '}
          <b>Không giới hạn</b>.
        </li>
        <li>
          <b>Oppo / Realme:</b> Cài đặt → Pin → Chrome → cho phép <b>hoạt động nền</b> và <b>tự khởi động</b>.
        </li>
        <li>
          <b>Vivo:</b> Cài đặt → Pin → <b>Mức tiêu thụ pin nền cao</b> → bật cho Chrome.
        </li>
        <li>
          <b>Samsung:</b> Cài đặt → Pin → Giới hạn sử dụng nền → bỏ Chrome khỏi <b>Ứng dụng ngủ</b>.
        </li>
        <li>Kiểm tra Chrome được phép hiện thông báo trong Cài đặt → Thông báo.</li>
      </ul>
    </details>
  )
}
