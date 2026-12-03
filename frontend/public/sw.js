/* Service worker của Trip Planner (docs/sdd-pwa-push.md §7.2). Viết tay, không qua bundler.
 * Không có fetch handler: không cache gì, mọi request đi thẳng mạng như khi chưa có SW. */

const DB_NAME = 'tp'
const STORE = 'session'
const GENERIC = { title: 'Trip Planner', body: 'Có cập nhật mới' }

self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()))

/** uid người đang đăng nhập trên máy này (FE ghi khi bật thông báo / mở app, xoá khi đăng xuất). */
function readUid() {
  return new Promise((resolve) => {
    const open = indexedDB.open(DB_NAME, 1)
    open.onupgradeneeded = () => open.result.createObjectStore(STORE)
    open.onerror = () => resolve(null)
    open.onsuccess = () => {
      try {
        const get = open.result.transaction(STORE, 'readonly').objectStore(STORE).get('uid')
        get.onsuccess = () => resolve(get.result ?? null)
        get.onerror = () => resolve(null)
      } catch {
        resolve(null)
      }
    }
  })
}

async function handlePush(event) {
  let data = null
  try {
    data = event.data ? event.data.json() : null
  } catch {
    data = null
  }
  const uid = await readUid()
  // Máy đã đăng xuất / người khác đăng nhập: không lộ nội dung, và tự huỷ đăng ký (§6.3).
  // Vẫn phải hiện 1 thông báo: Safari/Chrome phạt (thu hồi quyền) SW nhận push mà không hiện gì.
  if (!data || data.v !== 1 || uid == null || String(data.uid) !== String(uid)) {
    await self.registration.showNotification(GENERIC.title, {
      body: GENERIC.body,
      tag: 'generic',
      icon: '/icons/icon-192.png',
      badge: '/icons/badge-72.png',
      data: { url: '/trips' },
    })
    if (uid == null) {
      const subscription = await self.registration.pushManager.getSubscription()
      await subscription?.unsubscribe()
    }
    return
  }
  const tag = typeof data.tag === 'string' ? data.tag : 'trip'
  await self.registration.showNotification(data.title || GENERIC.title, {
    body: data.body || '',
    tag,
    renotify: tag.startsWith('chat-'),
    icon: '/icons/icon-192.png',
    badge: '/icons/badge-72.png',
    timestamp: typeof data.ts === 'number' ? data.ts : Date.now(),
    data: { url: typeof data.url === 'string' ? data.url : '/trips' },
  })
  if (self.navigator.setAppBadge) {
    await self.navigator.setAppBadge().catch(() => undefined)
  }
}

self.addEventListener('push', (event) => event.waitUntil(handlePush(event)))

async function openUrl(rawUrl) {
  // Chỉ mở đường dẫn trong app (cùng origin)
  let url = new URL('/trips', self.location.origin)
  try {
    const candidate = new URL(rawUrl || '/trips', self.location.origin)
    if (candidate.origin === self.location.origin) url = candidate
  } catch {
    /* giữ /trips */
  }
  const windows = await self.clients.matchAll({ type: 'window', includeUncontrolled: true })
  const existing = windows.find((client) => new URL(client.url).origin === self.location.origin)
  if (existing) {
    await existing.focus()
    if ('navigate' in existing) {
      await existing.navigate(url.href).catch(() => self.clients.openWindow(url.href))
    }
    return
  }
  await self.clients.openWindow(url.href)
}

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  event.waitUntil(openUrl(event.notification.data && event.notification.data.url))
})
