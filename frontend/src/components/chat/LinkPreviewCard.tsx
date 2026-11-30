import { ExternalLink, Play } from 'lucide-react'
import { useState } from 'react'
import { Skeleton } from '@/components/ui/skeleton'
import { cn } from '@/lib/utils'
import type { LinkPreviewResponse } from '@/types/chat'

function hostOf(url: string): string {
  try {
    return new URL(url).hostname.replace(/^www\./, '')
  } catch {
    return url
  }
}

const VIDEO_SITES = ['YouTube', 'TikTok']

/**
 * Thẻ xem trước link (docs/sdd-trip-chat.md 6.2): PENDING = khung xương; OK = ảnh 16:9 + tiêu đề; EMPTY / FAILED =
 * thẻ gọn chỉ có tên trang. Chữ hiện bằng React (không HTML); ảnh không gửi Referer.
 */
export function LinkPreviewCard({ link, mine }: { link: LinkPreviewResponse; mine: boolean }) {
  const [imageFailed, setImageFailed] = useState(false)
  const host = hostOf(link.url)

  if (link.status === 'PENDING') {
    return (
      <div className="w-64 max-w-full overflow-hidden rounded-item border border-border/60 bg-card" aria-busy="true">
        <Skeleton className="aspect-video w-full rounded-none" />
        <div className="grid gap-1.5 p-2.5">
          <Skeleton className="h-3 w-1/3" />
          <Skeleton className="h-4 w-4/5" />
        </div>
      </div>
    )
  }

  const ok = link.status === 'OK'
  const showImage = ok && link.imageUrl && !imageFailed
  const video = ok && link.siteName !== null && VIDEO_SITES.includes(link.siteName)
  const site = (ok && link.siteName) || (host.endsWith('tiktok.com') ? 'TikTok' : host)

  return (
    <a
      href={link.url}
      target="_blank"
      rel="noopener noreferrer nofollow"
      className={cn(
        'group/link block w-64 max-w-full overflow-hidden rounded-item border border-border/60 bg-card text-foreground',
        'transition-colors hover:bg-muted/60 focus-visible:outline-2 focus-visible:outline-ring',
        mine && 'self-end',
      )}
    >
      {showImage && link.imageUrl && (
        <div className="relative aspect-video w-full bg-muted">
          <img
            src={link.imageUrl}
            alt=""
            loading="lazy"
            referrerPolicy="no-referrer"
            className="size-full object-cover"
            onError={() => setImageFailed(true)}
          />
          {video && (
            <span className="absolute inset-0 grid place-items-center">
              <span className="grid size-11 place-items-center rounded-full bg-foreground/70 text-background">
                <Play className="size-5 fill-current" aria-hidden="true" />
              </span>
            </span>
          )}
        </div>
      )}
      <div className="grid gap-0.5 p-2.5">
        <span className="flex items-center gap-1 text-2xs font-medium text-muted-foreground uppercase">
          <span className="truncate">{site}</span>
          <ExternalLink className="size-3 shrink-0" aria-hidden="true" />
        </span>
        {ok && link.title ? (
          <span className="line-clamp-2 text-sm font-semibold leading-snug">{link.title}</span>
        ) : (
          <span className="truncate text-sm text-primary-strong">{link.url.replace(/^https?:\/\//, '')}</span>
        )}
        {ok && link.description && (
          <span className="line-clamp-2 text-xs text-muted-foreground">{link.description}</span>
        )}
      </div>
    </a>
  )
}
