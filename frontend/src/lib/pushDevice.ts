import { pushApi } from '@/api/push'
import { base64UrlToBytes, pushSupported } from '@/lib/pushState'
import type { PushConfigResponse, PushDeviceResponse, PushSubscriptionRequest } from '@/types/push'

/**
 * Đăng ký / huỷ thông báo đẩy cho thiết bị này (docs/sdd-pwa-push.md §7.3–7.4).
 * - localStorage `tp.pushDevice`: id thiết bị ở server + khoá VAPID đã dùng (đổi khoá → đăng ký lại).
 * - IndexedDB `tp/session/uid`: người đang đăng nhập; service worker so với `uid` trong push để không lộ nội dung
 *   cho người khác dùng chung máy.
 */

const DEVICE_KEY = 'tp.pushDevice'
const DB_NAME = 'tp'
const STORE = 'session'

interface StoredDevice {
  id: number
  key: string
}

function readDevice(): StoredDevice | null {
  try {
    const raw = localStorage.getItem(DEVICE_KEY)
    return raw ? (JSON.parse(raw) as StoredDevice) : null
  } catch {
    return null
  }
}

function writeDevice(device: StoredDevice | null) {
  if (device) localStorage.setItem(DEVICE_KEY, JSON.stringify(device))
  else localStorage.removeItem(DEVICE_KEY)
}

function withDb<T>(run: (store: IDBObjectStore) => IDBRequest<T>, mode: IDBTransactionMode): Promise<T | null> {
  return new Promise((resolve) => {
    if (!('indexedDB' in window)) return resolve(null)
    const open = indexedDB.open(DB_NAME, 1)
    open.onupgradeneeded = () => open.result.createObjectStore(STORE)
    open.onerror = () => resolve(null)
    open.onsuccess = () => {
      try {
        const request = run(open.result.transaction(STORE, mode).objectStore(STORE))
        request.onsuccess = () => resolve(request.result)
        request.onerror = () => resolve(null)
      } catch {
        resolve(null)
      }
    }
  })
}

export function setPushUid(uid: number) {
  return withDb((store) => store.put(uid, 'uid'), 'readwrite')
}

export function clearPushUid() {
  return withDb((store) => store.delete('uid'), 'readwrite')
}

function timeout<T>(promise: Promise<T>, ms: number): Promise<T | null> {
  return Promise.race([promise, new Promise<null>((resolve) => setTimeout(() => resolve(null), ms))])
}

/** Registration của /sw.js; chưa có (vd chạy dev) thì đăng ký luôn. */
async function registration(): Promise<ServiceWorkerRegistration | null> {
  if (!pushSupported()) return null
  const existing = await navigator.serviceWorker.getRegistration('/')
  if (existing) return existing
  try {
    await navigator.serviceWorker.register('/sw.js', { scope: '/' })
  } catch {
    return null
  }
  return timeout(navigator.serviceWorker.ready, 10_000)
}

export async function currentSubscription(): Promise<PushSubscription | null> {
  if (!pushSupported()) return null
  const reg = await navigator.serviceWorker.getRegistration('/')
  return reg ? reg.pushManager.getSubscription() : null
}

function toRequest(subscription: PushSubscription): PushSubscriptionRequest {
  const json = subscription.toJSON()
  return {
    endpoint: json.endpoint ?? subscription.endpoint,
    keys: { p256dh: json.keys?.p256dh ?? '', auth: json.keys?.auth ?? '' },
  }
}

async function subscribeFresh(reg: ServiceWorkerRegistration, config: PushConfigResponse, userId: number) {
  const subscription = await reg.pushManager.subscribe({
    userVisibleOnly: true,
    applicationServerKey: base64UrlToBytes(config.vapidPublicKey ?? ''),
  })
  const device = await pushApi.subscribe(toRequest(subscription))
  writeDevice({ id: device.id, key: config.vapidPublicKey ?? '' })
  await setPushUid(userId)
  return device
}

/** Bấm "Bật thông báo": xin quyền (phải gọi trong thao tác của người dùng) → đăng ký → báo server. */
export async function enableThisDevice(config: PushConfigResponse, userId: number): Promise<PushDeviceResponse> {
  if (!config.enabled || !config.vapidPublicKey) throw new Error('Máy chủ chưa bật thông báo đẩy')
  const permission = await Notification.requestPermission()
  if (permission !== 'granted') throw new PushPermissionError(permission)
  const reg = await registration()
  if (!reg) throw new Error('Trình duyệt này không hỗ trợ thông báo')
  const existing = await reg.pushManager.getSubscription()
  if (existing && readDevice()?.key === config.vapidPublicKey) {
    const device = await pushApi.subscribe(toRequest(existing))
    writeDevice({ id: device.id, key: config.vapidPublicKey })
    await setPushUid(userId)
    return device
  }
  await existing?.unsubscribe()
  return subscribeFresh(reg, config, userId)
}

export class PushPermissionError extends Error {
  readonly permission: NotificationPermission

  constructor(permission: NotificationPermission) {
    super(permission === 'denied' ? 'Bạn đã chặn thông báo cho trang này' : 'Chưa cho phép thông báo')
    this.permission = permission
  }
}

/**
 * Tắt thông báo trên thiết bị này. Đăng xuất gọi hàm này (tối đa 2 giây): mạng lỗi thì vẫn đăng xuất, SW tự giấu nội
 * dung nhờ đã xoá uid.
 */
export async function disableThisDevice({ callServer = true } = {}) {
  const device = readDevice()
  writeDevice(null)
  await clearPushUid()
  if (callServer && device) {
    await timeout(
      pushApi.remove(device.id).catch(() => undefined),
      2000,
    )
  }
  const subscription = await timeout(currentSubscription(), 1000)
  await subscription?.unsubscribe().catch(() => false)
}

/** Thiết bị này đã từng bật thông báo (theo localStorage). */
export function wasEnabledHere() {
  return readDevice() !== null
}

export function thisDeviceId() {
  return readDevice()?.id ?? null
}

/**
 * Mở app khi đã đăng nhập: quyền đã cấp thì đồng bộ lại (cập nhật "lần cuối thấy", đổi endpoint, đổi khoá VAPID).
 * Không bao giờ tự xin quyền.
 */
export async function syncThisDevice(config: PushConfigResponse, userId: number) {
  if (!pushSupported() || Notification.permission !== 'granted' || !config.enabled || !config.vapidPublicKey) return
  const reg = await navigator.serviceWorker.getRegistration('/')
  if (!reg) return
  const subscription = await reg.pushManager.getSubscription()
  const stored = readDevice()
  if (subscription && stored && stored.key !== config.vapidPublicKey) {
    await subscription.unsubscribe()
    await subscribeFresh(reg, config, userId)
    return
  }
  if (subscription) {
    const device = await pushApi.subscribe(toRequest(subscription))
    writeDevice({ id: device.id, key: config.vapidPublicKey })
    await setPushUid(userId)
    return
  }
  if (stored) await subscribeFresh(reg, config, userId)
}
