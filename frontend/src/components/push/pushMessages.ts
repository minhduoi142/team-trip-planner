import { getErrorMessage } from '@/lib/api'
import { PushPermissionError } from '@/lib/pushDevice'

/** Câu báo lỗi khi bật thông báo thất bại. */
export function enablePushErrorMessage(error: unknown) {
  if (error instanceof PushPermissionError) {
    return error.permission === 'denied'
      ? 'Bạn đã chặn thông báo. Mở cài đặt trang web của trình duyệt để cho phép lại.'
      : 'Bạn chưa cho phép thông báo.'
  }
  if (error instanceof DOMException) return 'Trình duyệt không đăng ký được thông báo, thử lại sau.'
  return getErrorMessage(error)
}
