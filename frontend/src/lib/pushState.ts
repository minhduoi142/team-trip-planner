import { isStandalone, platform } from '@/lib/pwa'

/**
 * Trạng thái thông báo đẩy của thiết bị này (docs/sdd-pwa-push.md §7.3):
 * - unsupported: trình duyệt không có Push API
 * - needs-install: iPhone/iPad chưa thêm vào màn hình chính (iOS chỉ cho app đã cài nhận thông báo)
 * - default: chưa hỏi quyền
 * - denied: đã chặn quyền thông báo
 * - subscribed: đang nhận
 */
export type PushDeviceState = 'unsupported' | 'needs-install' | 'default' | 'denied' | 'subscribed'

export function pushSupported() {
  return 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window
}

export function computePushState(hasSubscription: boolean): PushDeviceState {
  const p = platform()
  if ((p === 'ios-safari' || p === 'ios-other') && !isStandalone()) return 'needs-install'
  if (!pushSupported()) return 'unsupported'
  if (Notification.permission === 'denied') return 'denied'
  if (Notification.permission === 'granted' && hasSubscription) return 'subscribed'
  return 'default'
}

/** Khoá VAPID (base64url) → Uint8Array cho applicationServerKey. */
export function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const padded = value.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (value.length % 4)) % 4)
  const raw = atob(padded)
  const bytes = new Uint8Array(new ArrayBuffer(raw.length))
  for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i)
  return bytes
}

export function bytesToBase64Url(buffer: ArrayBuffer | null): string {
  if (!buffer) return ''
  let raw = ''
  new Uint8Array(buffer).forEach((b) => (raw += String.fromCharCode(b)))
  return btoa(raw).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}
