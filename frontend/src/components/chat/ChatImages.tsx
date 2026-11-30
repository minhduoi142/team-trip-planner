import { ChevronLeft, ChevronRight, Download, ImageOff } from 'lucide-react'
import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogTitle } from '@/components/ui/dialog'
import { Skeleton } from '@/components/ui/skeleton'
import { useChatImage } from '@/hooks/useChat'
import { useObjectUrl } from '@/lib/objectUrl'
import { cn } from '@/lib/utils'
import type { ChatImageResponse } from '@/types/chat'

function ChatImageTile({
  messageId,
  image,
  single,
  onOpen,
}: {
  messageId: number
  image: ChatImageResponse
  single: boolean
  onOpen: () => void
}) {
  const query = useChatImage(messageId, image.index)
  const url = useObjectUrl(query.data)
  // Ảnh đơn giữ đúng tỉ lệ (giới hạn 3:4 .. 16:9 cho khỏi quá dài); nhiều ảnh thì ô vuông
  const ratio =
    single && image.width && image.height ? Math.min(16 / 9, Math.max(3 / 4, image.width / image.height)) : 1
  return (
    <button
      type="button"
      onClick={onOpen}
      className="relative block w-full overflow-hidden rounded-item bg-muted focus-visible:outline-2 focus-visible:outline-ring"
      style={{ aspectRatio: ratio }}
      aria-label={`Xem ảnh ${image.index + 1}`}
    >
      {url ? (
        <img src={url} alt="" className="size-full object-cover" draggable={false} />
      ) : query.isError ? (
        <span className="grid size-full place-items-center text-muted-foreground">
          <ImageOff className="size-5" aria-hidden="true" />
        </span>
      ) : (
        <Skeleton className="size-full rounded-none" />
      )}
    </button>
  )
}

/** Lưới 1–4 ảnh của một tin; bấm để xem lớn và lưu về máy. */
export function ChatImages({ messageId, images }: { messageId: number; images: ChatImageResponse[] }) {
  const [open, setOpen] = useState<number | null>(null)
  if (images.length === 0) return null
  const single = images.length === 1
  return (
    <>
      <div className={cn('grid w-64 max-w-full gap-1', !single && 'grid-cols-2')}>
        {images.map((image) => (
          <ChatImageTile
            key={image.index}
            messageId={messageId}
            image={image}
            single={single}
            onOpen={() => setOpen(image.index)}
          />
        ))}
      </div>
      <Dialog open={open !== null} onOpenChange={(o) => !o && setOpen(null)}>
        <DialogContent className="max-h-[94svh] sm:max-w-3xl">
          <DialogTitle className="sr-only">Ảnh trong tin nhắn</DialogTitle>
          <DialogDescription className="sr-only">
            Ảnh {open === null ? '' : open + 1} / {images.length}
          </DialogDescription>
          {open !== null && <ImageViewer messageId={messageId} count={images.length} index={open} onIndex={setOpen} />}
        </DialogContent>
      </Dialog>
    </>
  )
}

function ImageViewer({
  messageId,
  count,
  index,
  onIndex,
}: {
  messageId: number
  count: number
  index: number
  onIndex: (i: number) => void
}) {
  const query = useChatImage(messageId, index)
  const url = useObjectUrl(query.data)
  const ext = query.data?.type === 'image/png' ? 'png' : query.data?.type === 'image/webp' ? 'webp' : 'jpg'

  const save = () => {
    if (!url) return
    const a = document.createElement('a')
    a.href = url
    a.download = `anh-chat-${messageId}-${index + 1}.${ext}`
    a.click()
  }

  return (
    <div className="grid gap-3">
      <div className="relative grid min-h-48 place-items-center">
        {url ? (
          <img src={url} alt="" className="max-h-[75svh] w-auto max-w-full rounded-item object-contain" />
        ) : (
          <Skeleton className="h-72 w-full" />
        )}
        {count > 1 && (
          <>
            <Button
              variant="secondary"
              size="icon"
              className="absolute top-1/2 left-1 -translate-y-1/2 rounded-full"
              aria-label="Ảnh trước"
              disabled={index === 0}
              onClick={() => onIndex(index - 1)}
            >
              <ChevronLeft />
            </Button>
            <Button
              variant="secondary"
              size="icon"
              className="absolute top-1/2 right-1 -translate-y-1/2 rounded-full"
              aria-label="Ảnh sau"
              disabled={index === count - 1}
              onClick={() => onIndex(index + 1)}
            >
              <ChevronRight />
            </Button>
          </>
        )}
      </div>
      <div className="flex items-center justify-between gap-2">
        <span className="text-sm text-muted-foreground">{count > 1 ? `${index + 1} / ${count}` : ''}</span>
        <Button variant="outline" onClick={save} disabled={!url}>
          <Download /> Lưu ảnh
        </Button>
      </div>
    </div>
  )
}
