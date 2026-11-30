import { useEffect, useMemo } from 'react'

/**
 * Object URL cho Blob, dùng chung theo Blob và đếm số chỗ đang dùng. Chỉ thu hồi khi không còn ai dùng sau một nhịp
 * ngắn: React StrictMode (dev) chạy effect hai lần, thu hồi ngay trong cleanup đầu sẽ làm <img> nhận URL đã chết.
 */
const entries = new Map<Blob, { url: string; refs: number; timer: number | null }>()

function urlFor(blob: Blob): string {
  let entry = entries.get(blob)
  if (!entry) {
    entry = { url: URL.createObjectURL(blob), refs: 0, timer: null }
    entries.set(blob, entry)
  }
  return entry.url
}

function retain(blob: Blob) {
  const entry = entries.get(blob)
  if (!entry) return
  entry.refs++
  if (entry.timer !== null) {
    window.clearTimeout(entry.timer)
    entry.timer = null
  }
}

function release(blob: Blob) {
  const entry = entries.get(blob)
  if (!entry) return
  entry.refs = Math.max(0, entry.refs - 1)
  if (entry.refs === 0 && entry.timer === null) {
    entry.timer = window.setTimeout(() => {
      if (entry.refs === 0) {
        URL.revokeObjectURL(entry.url)
        entries.delete(blob)
      }
    }, 1000)
  }
}

/** URL tạm cho Blob (ảnh riêng tư tải kèm token); tự thu hồi khi không component nào còn dùng. */
export function useObjectUrl(blob: Blob | undefined | null): string | null {
  const url = useMemo(() => (blob ? urlFor(blob) : null), [blob])
  useEffect(() => {
    if (!blob) return
    urlFor(blob) // StrictMode có thể đã thu hồi giữa hai lần chạy effect
    retain(blob)
    return () => release(blob)
  }, [blob])
  return url
}
