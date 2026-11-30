import { AlertCircle, ImagePlus, Loader2, Pencil, SendHorizontal, X } from 'lucide-react'
import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { toast } from 'sonner'
import { chatApi } from '@/api/chat'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { getErrorMessage } from '@/lib/api'
import { compressImage, ImageDecodeError } from '@/lib/imageCompress'
import { cn } from '@/lib/utils'

export const MAX_BODY = 2000
export const MAX_IMAGES = 4
const IMAGE_EXT: Record<string, string> = { 'image/webp': 'webp', 'image/jpeg': 'jpg', 'image/png': 'png' }

/** Ảnh đã chọn: tải lên ngay (kho riêng tư), gửi tin chỉ mang key. */
interface Attachment {
  id: string
  previewUrl: string
  status: 'uploading' | 'done' | 'error'
  progress: number
  key: string | null
}

interface ChatComposerProps {
  tripId: number
  /** Đang sửa tin nào (null = soạn tin mới) */
  editing: { id: number; body: string } | null
  onCancelEdit: () => void
  onSubmit: (body: string, imageKeys: string[]) => Promise<void> | void
  onTyping: () => void
  submitting: boolean
}

/** Màn hình cảm ứng: Enter xuống dòng, gửi bằng nút (bàn phím ảo không có Shift+Enter tiện tay). */
function isTouchScreen(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(pointer: coarse)').matches === true
}

/**
 * Ô soạn tin. Máy tính: Enter gửi, Shift+Enter xuống dòng; cảm ứng: Enter xuống dòng. Bỏ qua Enter khi bộ gõ tiếng
 * Việt đang ghép chữ (isComposing).
 */
export function ChatComposer({ tripId, editing, onCancelEdit, onSubmit, onTyping, submitting }: ChatComposerProps) {
  const [draft, setDraft] = useState('')
  const [editDraft, setEditDraft] = useState<{ id: number; text: string } | null>(null)
  const [attachments, setAttachments] = useState<Attachment[]>([])
  const ref = useRef<HTMLTextAreaElement>(null)
  const fileRef = useRef<HTMLInputElement>(null)

  // Thu hồi ảnh xem trước khi rời tab
  const attachmentsRef = useRef(attachments)
  useEffect(() => {
    attachmentsRef.current = attachments
  }, [attachments])
  useEffect(() => () => attachmentsRef.current.forEach((a) => URL.revokeObjectURL(a.previewUrl)), [])

  const update = (id: string, patch: Partial<Attachment>) =>
    setAttachments((prev) => prev.map((a) => (a.id === id ? { ...a, ...patch } : a)))

  const removeAttachment = (id: string) =>
    setAttachments((prev) => {
      const gone = prev.find((a) => a.id === id)
      if (gone) URL.revokeObjectURL(gone.previewUrl)
      return prev.filter((a) => a.id !== id)
    })

  const pickImages = (files: FileList | null) => {
    if (!files) return
    const room = MAX_IMAGES - attachments.length
    const chosen = Array.from(files).slice(0, Math.max(0, room))
    if (files.length > room) toast.info(`Mỗi tin tối đa ${MAX_IMAGES} ảnh`)
    for (const file of chosen) {
      const id = `${Date.now()}-${Math.random().toString(36).slice(2)}`
      setAttachments((prev) => [
        ...prev,
        { id, previewUrl: URL.createObjectURL(file), status: 'uploading', progress: 0, key: null },
      ])
      void (async () => {
        try {
          const blob = await compressImage(file)
          const name = `anh.${IMAGE_EXT[blob.type] ?? 'jpg'}`
          const res = await chatApi.uploadImage(tripId, blob, name, (progress) => update(id, { progress }))
          update(id, { status: 'done', key: res.imageKey, progress: 100 })
        } catch (error) {
          update(id, { status: 'error' })
          toast.error(error instanceof ImageDecodeError ? error.message : getErrorMessage(error))
        }
      })()
    }
  }

  // Bắt đầu sửa tin khác → nạp nội dung tin đó (state tách riêng để không mất bản nháp tin mới)
  const value = editing ? (editDraft?.id === editing.id ? editDraft.text : editing.body) : draft
  const setValue = (text: string) => {
    if (editing) setEditDraft({ id: editing.id, text })
    else setDraft(text)
  }

  useEffect(() => {
    if (editing) ref.current?.focus()
  }, [editing])

  // Tự giãn chiều cao theo nội dung (tối đa ~6 dòng)
  useEffect(() => {
    const el = ref.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`
  }, [value])

  const trimmed = value.trim()
  const tooLong = value.length > MAX_BODY
  const readyKeys = editing ? [] : attachments.flatMap((a) => (a.status === 'done' && a.key ? [a.key] : []))
  const uploading = !editing && attachments.some((a) => a.status === 'uploading')
  const disabled = submitting || uploading || (trimmed.length === 0 && readyKeys.length === 0) || tooLong

  const submit = async () => {
    if (disabled) return
    const body = trimmed
    try {
      await onSubmit(body, readyKeys)
      if (editing) setEditDraft(null)
      else {
        setDraft('')
        attachments.forEach((a) => URL.revokeObjectURL(a.previewUrl))
        setAttachments([])
      }
    } catch {
      // nơi gọi đã báo lỗi; giữ nguyên nội dung để sửa / gửi lại
    }
  }

  const onKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && !isTouchScreen()) {
      e.preventDefault()
      void submit()
    } else if (e.key === 'Escape' && editing) {
      e.preventDefault()
      setEditDraft(null)
      onCancelEdit()
    }
  }

  return (
    <div className="border-t border-border/60 bg-card p-2 sm:p-3">
      {editing && (
        <div className="mb-2 flex items-center gap-2 rounded-control bg-muted px-3 py-1.5 text-xs text-muted-foreground">
          <Pencil className="size-3.5 shrink-0" aria-hidden="true" />
          <span className="min-w-0 flex-1 truncate">Đang sửa tin nhắn</span>
          <Button
            variant="ghost"
            size="icon-xs"
            className="relative touch-target"
            aria-label="Hủy sửa"
            onClick={() => {
              setEditDraft(null)
              onCancelEdit()
            }}
          >
            <X />
          </Button>
        </div>
      )}
      {!editing && attachments.length > 0 && (
        <ul className="mb-2 flex gap-2 overflow-x-auto no-scrollbar" aria-label="Ảnh sẽ gửi">
          {attachments.map((a) => (
            <li key={a.id} className="relative size-16 shrink-0 overflow-hidden rounded-item bg-muted">
              <img src={a.previewUrl} alt="" className="size-full object-cover" />
              {a.status !== 'done' && (
                <span
                  className={cn(
                    'absolute inset-0 grid place-items-center text-2xs font-semibold',
                    a.status === 'error' ? 'bg-destructive/60 text-white' : 'bg-foreground/40 text-background',
                  )}
                >
                  {a.status === 'error' ? (
                    <AlertCircle className="size-5" aria-label="Tải ảnh lỗi" />
                  ) : a.progress > 0 ? (
                    `${a.progress}%`
                  ) : (
                    <Loader2 className="size-5 animate-spin" aria-label="Đang tải ảnh" />
                  )}
                </span>
              )}
              <button
                type="button"
                className="absolute top-0.5 right-0.5 grid size-5 place-items-center rounded-full bg-foreground/70 text-background"
                aria-label="Bỏ ảnh này"
                onClick={() => removeAttachment(a.id)}
              >
                <X className="size-3" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <form
        className="flex items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault()
          void submit()
        }}
      >
        {!editing && (
          <>
            <input
              ref={fileRef}
              type="file"
              accept="image/*"
              multiple
              className="hidden"
              onChange={(e) => {
                pickImages(e.target.files)
                e.target.value = ''
              }}
            />
            <Button
              type="button"
              variant="ghost"
              size="icon"
              className="size-11 shrink-0 text-muted-foreground"
              aria-label="Gửi ảnh"
              disabled={attachments.length >= MAX_IMAGES}
              onClick={() => fileRef.current?.click()}
            >
              <ImagePlus />
            </Button>
          </>
        )}
        <div className="min-w-0 flex-1">
          <Textarea
            ref={ref}
            rows={1}
            value={value}
            onChange={(e) => {
              setValue(e.target.value)
              if (!editing && e.target.value.trim()) onTyping()
            }}
            onKeyDown={onKeyDown}
            placeholder="Nhắn cho cả nhóm…"
            aria-label="Nội dung tin nhắn"
            aria-invalid={tooLong || undefined}
            className="max-h-40 min-h-11 resize-none py-2.5"
          />
          {value.length > MAX_BODY - 200 && (
            <p className={cn('mt-1 text-right text-2xs', tooLong ? 'text-destructive' : 'text-muted-foreground')}>
              {value.length}/{MAX_BODY}
            </p>
          )}
        </div>
        <Button type="submit" size="icon" className="size-11 shrink-0" disabled={disabled} aria-label="Gửi">
          <SendHorizontal />
        </Button>
      </form>
    </div>
  )
}
