/**
 * PWA (docs/sdd-pwa-push.md §7.1): đăng ký service worker, nhận biết nền tảng, nút "Cài ứng dụng".
 * Không cache gì: SW chỉ để nhận thông báo đẩy.
 */

export type Platform = 'ios-safari' | 'ios-other' | 'android' | 'desktop'

/** Sự kiện Chrome/Edge bắn ra khi app cài được (không có trong lib.dom). */
export interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>
}

const INSTALL_EVENT = 'tp:install-available'
let deferredPrompt: BeforeInstallPromptEvent | null = null

/** Gọi 1 lần lúc khởi động: bản build luôn đăng ký; dev chỉ khi VITE_SW_DEV=true. */
export function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return
  if (!import.meta.env.PROD && import.meta.env.VITE_SW_DEV !== 'true') return
  const register = () => {
    navigator.serviceWorker.register('/sw.js', { scope: '/' }).catch(() => undefined)
  }
  if (document.readyState === 'complete') register()
  else window.addEventListener('load', register, { once: true })
}

/** Giữ lại lời mời cài của Chrome/Edge để hiện nút riêng của app. */
export function captureInstallPrompt() {
  window.addEventListener('beforeinstallprompt', (event) => {
    event.preventDefault()
    deferredPrompt = event as BeforeInstallPromptEvent
    window.dispatchEvent(new Event(INSTALL_EVENT))
  })
  window.addEventListener('appinstalled', () => {
    deferredPrompt = null
    window.dispatchEvent(new Event(INSTALL_EVENT))
  })
}

export function canPromptInstall() {
  return deferredPrompt !== null
}

/** @returns true nếu người dùng đồng ý cài */
export async function promptInstall(): Promise<boolean> {
  const prompt = deferredPrompt
  if (!prompt) return false
  deferredPrompt = null
  await prompt.prompt()
  const choice = await prompt.userChoice
  window.dispatchEvent(new Event(INSTALL_EVENT))
  return choice.outcome === 'accepted'
}

export function onInstallAvailabilityChange(listener: () => void) {
  window.addEventListener(INSTALL_EVENT, listener)
  return () => window.removeEventListener(INSTALL_EVENT, listener)
}

/** Đang chạy như app đã cài (mở từ màn hình chính). */
export function isStandalone() {
  return (
    window.matchMedia('(display-mode: standalone)').matches ||
    (navigator as Navigator & { standalone?: boolean }).standalone === true
  )
}

export function platform(): Platform {
  const ua = navigator.userAgent
  // iPadOS 13+ báo là Mac: nhận ra bằng màn hình cảm ứng
  const ios = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1)
  if (ios) return /CriOS|FxiOS|EdgiOS|OPiOS/.test(ua) ? 'ios-other' : 'ios-safari'
  if (/Android/i.test(ua)) return 'android'
  return 'desktop'
}

export function isMobile() {
  return platform() !== 'desktop'
}

const DISMISS_DAYS = 30

/** Banner/thẻ mời đóng thì ẩn 30 ngày. */
export const dismissals = {
  isDismissed(key: string) {
    const at = Number(localStorage.getItem(key) ?? 0)
    return at > 0 && Date.now() - at < DISMISS_DAYS * 24 * 3600 * 1000
  },
  dismiss(key: string) {
    localStorage.setItem(key, String(Date.now()))
  },
}

export const INSTALL_DISMISS_KEY = 'tp.installDismissedAt'
export const PUSH_INVITE_DISMISS_KEY = 'tp.pushInviteDismissedAt'

/** Xoá số đỏ trên biểu tượng app khi người dùng mở app. */
export function clearAppBadge() {
  const nav = navigator as Navigator & { clearAppBadge?: () => Promise<void> }
  nav.clearAppBadge?.().catch(() => undefined)
}
