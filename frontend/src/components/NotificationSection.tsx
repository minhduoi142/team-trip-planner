import dayjs from 'dayjs'
import { CheckCircle2, Clock, Send } from 'lucide-react'
import { Fragment, useState, type FormEvent } from 'react'
import { toast } from 'sonner'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { ChoiceChips } from '@/components/common/ChoiceChips'
import { FieldError } from '@/components/common/layout'
import { TabErrorState } from '@/components/common/states'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Skeleton } from '@/components/ui/skeleton'
import { Switch } from '@/components/ui/switch'
import {
  useNotificationSettings,
  useRemoveNotifyEmail,
  useRequestNotifyEmail,
  useSendTestEmail,
  useUpdateNotificationPrefs,
} from '@/hooks/useNotificationSettings'
import { BatteryTips } from './push/BatteryTips'
import { InstallAppCard } from './push/InstallAppCard'
import { PushDeviceCard } from './push/PushDeviceCard'
import { getErrorMessage, getFieldErrors } from '@/lib/api'
import { platform } from '@/lib/pwa'
import type { NotificationPrefsRequest, NotificationSettingsResponse } from '@/types/notification'

type PrefKey = keyof NotificationSettingsResponse

/** Bảng tuỳ chọn: hàng = loại, cột = Email | Điện thoại (docs/sdd-pwa-push.md §7.3). */
/** {@code email} null = loại này không có email (chat chỉ đẩy lên điện thoại). */
const CATEGORY_ROWS: { label: string; hint: string; email: PrefKey | null; push: PrefKey }[] = [
  {
    label: 'Đếm ngược ngày đi',
    hint: 'Bản tin mỗi sáng tới ngày khởi hành',
    email: 'countdownEnabled',
    push: 'pushCountdownEnabled',
  },
  {
    label: 'Nhắc chốt ngày',
    hint: 'Khi nhóm chưa chốt: ai chưa điền lịch rảnh, khung nào hợp nhất',
    email: 'planningEnabled',
    push: 'pushPlanningEnabled',
  },
  { label: 'Thành viên', hint: 'Có người vào hoặc rời nhóm', email: 'memberEnabled', push: 'pushMemberEnabled' },
  {
    label: 'Chi tiêu',
    hint: 'Khoản chi và chuyển khoản liên quan đến bạn',
    email: 'expenseEnabled',
    push: 'pushExpenseEnabled',
  },
  {
    label: 'Tin nhắn chat',
    hint: 'Tin mới khi bạn không mở phòng chat, tối đa 1 thông báo mỗi 30 giây',
    email: null,
    push: 'pushChatEnabled',
  },
]

type Frequency = 'daily' | 'milestones'
const FREQUENCY_OPTIONS = [
  { value: 'daily', label: 'Hằng ngày' },
  { value: 'milestones', label: 'Chỉ các mốc 7-3-1-0' },
] as const

/** Hồ sơ → Thông báo: thông báo trên điện thoại, email nhận thông báo (có xác minh), bật/tắt từng loại. */
export function NotificationSection() {
  const settings = useNotificationSettings()

  return (
    <div className="grid gap-5">
      <section className="grid gap-3" aria-labelledby="notify-device">
        <h3 id="notify-device" className="text-sm font-semibold">
          Thông báo trên điện thoại
        </h3>
        <InstallAppCard />
        <PushDeviceCard />
        {platform() === 'android' && <BatteryTips />}
      </section>

      <section className="grid gap-3 border-t border-border pt-5" aria-labelledby="notify-email-title">
        <h3 id="notify-email-title" className="text-sm font-semibold">
          Email
        </h3>
        {settings.isPending ? (
          <div className="grid gap-2" aria-busy="true" aria-label="Đang tải">
            <Skeleton className="h-4 w-3/4 rounded-full" />
            <Skeleton className="h-10 w-full rounded-control" />
          </div>
        ) : settings.isError ? (
          <TabErrorState error={settings.error} onRetry={() => settings.refetch()} />
        ) : (
          <SettingsBody settings={settings.data} />
        )}
      </section>
    </div>
  )
}

function SettingsBody({ settings }: { settings: NotificationSettingsResponse }) {
  const updatePrefs = useUpdateNotificationPrefs()
  const sendTest = useSendTestEmail()

  const prefs: NotificationPrefsRequest = {
    emailEnabled: settings.emailEnabled,
    countdownEnabled: settings.countdownEnabled,
    memberEnabled: settings.memberEnabled,
    expenseEnabled: settings.expenseEnabled,
    planningEnabled: settings.planningEnabled,
    countdownEmailDaily: settings.countdownEmailDaily,
    pushEnabled: settings.pushEnabled,
    pushCountdownEnabled: settings.pushCountdownEnabled,
    pushPlanningEnabled: settings.pushPlanningEnabled,
    pushMemberEnabled: settings.pushMemberEnabled,
    pushExpenseEnabled: settings.pushExpenseEnabled,
    pushChatEnabled: settings.pushChatEnabled,
    pushHideContent: settings.pushHideContent,
  }
  const toggle = (key: PrefKey, value: boolean) =>
    updatePrefs.mutate({ ...prefs, [key]: value }, { onError: (e) => toast.error(getErrorMessage(e)) })

  return (
    <div className="grid divide-y divide-border">
      {!settings.mailConfigured && (
        <p className="mb-4 rounded-item bg-warning-soft px-3 py-2 text-sm text-warning-soft-foreground">
          Máy chủ chưa bật gửi email, nên tạm thời chưa có thư nào được gửi đi.
        </p>
      )}

      <div className="pb-4">
        <EmailBlock settings={settings} />
      </div>

      <div className="grid gap-3 py-4">
        <p className="text-sm font-semibold">Nhận những gì</p>
        <div className="grid grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-x-4 gap-y-3">
          <span />
          <span className="text-center text-xs font-semibold text-muted-foreground">Email</span>
          <span className="text-center text-xs font-semibold text-muted-foreground">Điện thoại</span>

          <span className="text-sm font-semibold">Tất cả</span>
          <Switch
            aria-label="Nhận email thông báo"
            checked={settings.emailEnabled}
            onCheckedChange={(v) => toggle('emailEnabled', v)}
            className="justify-self-center"
          />
          <Switch
            aria-label="Nhận thông báo trên điện thoại"
            checked={settings.pushEnabled}
            onCheckedChange={(v) => toggle('pushEnabled', v)}
            className="justify-self-center"
          />

          {CATEGORY_ROWS.map((row) => (
            <Fragment key={row.label}>
              <span className="grid gap-0.5">
                <span className="text-sm">{row.label}</span>
                <span className="text-xs text-muted-foreground">{row.hint}</span>
              </span>
              {row.email ? (
                <Switch
                  aria-label={`Email: ${row.label}`}
                  checked={settings[row.email] === true}
                  disabled={!settings.emailEnabled}
                  onCheckedChange={(v) => row.email && toggle(row.email, v)}
                  className="justify-self-center"
                />
              ) : (
                <span className="justify-self-center text-sm text-muted-foreground" aria-label="Không có email">
                  –
                </span>
              )}
              <Switch
                aria-label={`Điện thoại: ${row.label}`}
                checked={settings[row.push] === true}
                disabled={!settings.pushEnabled}
                onCheckedChange={(v) => toggle(row.push, v)}
                className="justify-self-center"
              />
            </Fragment>
          ))}
        </div>
      </div>

      <div className="flex items-start justify-between gap-4 py-4">
        <span className="grid gap-0.5">
          <span className="text-sm font-semibold">Ẩn nội dung tin nhắn</span>
          <span className="text-xs text-muted-foreground">
            Thông báo chat chỉ hiện "3 tin nhắn mới", không hiện ai nói gì trên màn hình khoá.
          </span>
        </span>
        <Switch
          aria-label="Ẩn nội dung tin nhắn trên màn hình khoá"
          checked={settings.pushHideContent}
          disabled={!settings.pushEnabled || !settings.pushChatEnabled}
          onCheckedChange={(v) => toggle('pushHideContent', v)}
        />
      </div>

      <div className="grid gap-2 py-4">
        <p className="text-sm font-semibold">Email đếm ngược</p>
        <ChoiceChips<Frequency>
          label="Tần suất email đếm ngược"
          size="sm"
          options={FREQUENCY_OPTIONS}
          value={settings.countdownEmailDaily ? 'daily' : 'milestones'}
          onChange={(v) => toggle('countdownEmailDaily', v === 'daily')}
        />
        <p className="text-xs text-muted-foreground">
          {settings.countdownEmailDaily
            ? 'Mỗi sáng trong 30 ngày cuối, xa hơn thì mỗi tuần 1 lần. Điện thoại vẫn nhận mỗi ngày.'
            : 'Chỉ khi còn 7, 3, 1 ngày và ngày khởi hành. Điện thoại vẫn nhận mỗi ngày.'}
        </p>
      </div>

      <div className="pt-4">
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={!settings.notifyEmail || !settings.mailConfigured || sendTest.isPending}
          onClick={() =>
            sendTest.mutate(undefined, {
              onSuccess: () => toast.success(`Đã gửi mail thử tới ${settings.notifyEmail}`),
              onError: (e) => toast.error(getErrorMessage(e)),
            })
          }
        >
          <Send />
          {sendTest.isPending ? 'Đang gửi…' : 'Gửi mail thử'}
        </Button>
      </div>
    </div>
  )
}

function EmailBlock({ settings }: { settings: NotificationSettingsResponse }) {
  const request = useRequestNotifyEmail()
  const remove = useRemoveNotifyEmail()
  const [editing, setEditing] = useState(false)
  const [email, setEmail] = useState('')
  const [error, setError] = useState<string>()
  const [confirmRemove, setConfirmRemove] = useState(false)

  const submit = (event: FormEvent) => {
    event.preventDefault()
    const value = email.trim()
    if (!value) {
      setError('Nhập email')
      return
    }
    setError(undefined)
    request.mutate(value, {
      onSuccess: (next) => {
        setEditing(false)
        setEmail('')
        toast.success(
          next.notifyEmail === value.toLowerCase() && !next.pendingEmail
            ? 'Đã đặt email nhận thông báo'
            : `Đã gửi link xác minh tới ${value}`,
        )
      },
      onError: (e) => {
        const fieldError = getFieldErrors(e).email
        if (fieldError) setError(fieldError)
        else toast.error(getErrorMessage(e))
      },
    })
  }

  const resend = (address: string) =>
    request.mutate(address, {
      onSuccess: () => toast.success(`Đã gửi lại link xác minh tới ${address}`),
      onError: (e) => toast.error(getErrorMessage(e)),
    })

  const showForm = editing || (!settings.notifyEmail && !settings.pendingEmail)

  return (
    <div className="grid gap-2.5">
      {settings.notifyEmail && (
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <p className="flex min-w-0 items-center gap-2 text-sm text-muted-foreground">
            <CheckCircle2 className="size-4 shrink-0 text-success" />
            <span className="min-w-0 truncate">
              Nhận thư tại <b className="text-foreground">{settings.notifyEmail}</b>
            </span>
          </p>
          {!editing && (
            <div className="flex gap-1">
              <Button type="button" variant="ghost" size="sm" onClick={() => setEditing(true)}>
                Đổi
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                className="text-destructive hover:bg-destructive/10"
                disabled={remove.isPending}
                onClick={() => setConfirmRemove(true)}
              >
                Gỡ
              </Button>
            </div>
          )}
        </div>
      )}

      {settings.pendingEmail && (
        <div className="grid gap-1.5 rounded-item bg-muted/60 px-3 py-2.5 text-sm">
          <p className="flex items-start gap-2 text-muted-foreground">
            <Clock className="mt-0.5 size-4 shrink-0 text-primary-strong" />
            <span className="min-w-0 break-words">
              Đã gửi link xác minh tới <b className="text-foreground">{settings.pendingEmail}</b>
              {settings.pendingExpiresAt && <> (hết hạn {dayjs(settings.pendingExpiresAt).format('HH:mm DD/MM')})</>}.
              Mở hộp thư để xác nhận nhé.
            </span>
          </p>
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="justify-self-start"
            disabled={request.isPending || !settings.mailConfigured}
            onClick={() => resend(settings.pendingEmail as string)}
          >
            Gửi lại link
          </Button>
        </div>
      )}

      {showForm ? (
        <form onSubmit={submit} className="grid gap-1.5" noValidate>
          <Label htmlFor="notify-email">{settings.notifyEmail ? 'Email mới' : 'Email nhận thông báo'}</Label>
          <div className="flex gap-2">
            <Input
              id="notify-email"
              type="email"
              inputMode="email"
              autoComplete="email"
              placeholder="ban@gmail.com"
              maxLength={254}
              value={email}
              aria-invalid={Boolean(error)}
              aria-describedby={error ? 'notify-email-error' : 'notify-email-hint'}
              onChange={(e) => setEmail(e.target.value)}
              className="min-w-0 flex-1"
            />
            <Button type="submit" size="sm" disabled={request.isPending} className="shrink-0">
              {request.isPending ? 'Đang gửi…' : 'Xác minh'}
            </Button>
          </div>
          {error && <FieldError id="notify-email-error">{error}</FieldError>}
          <div className="flex items-center justify-between gap-2">
            <p id="notify-email-hint" className="text-xs text-muted-foreground">
              Chúng tôi sẽ gửi 1 link để xác nhận đây là hộp thư của bạn.
            </p>
            {editing && (
              <Button type="button" variant="ghost" size="sm" onClick={() => setEditing(false)}>
                Huỷ
              </Button>
            )}
          </div>
        </form>
      ) : (
        !settings.notifyEmail &&
        settings.pendingEmail && (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className="justify-self-start"
            onClick={() => setEditing(true)}
          >
            Dùng email khác
          </Button>
        )
      )}

      <ConfirmDialog
        open={confirmRemove}
        onOpenChange={setConfirmRemove}
        title="Gỡ email nhận thông báo?"
        description={`Bạn sẽ không nhận email thông báo nào nữa${settings.notifyEmail ? ` tại ${settings.notifyEmail}` : ''} cho tới khi xác minh lại một email.`}
        confirmLabel="Gỡ email"
        destructive
        pending={remove.isPending}
        onConfirm={() =>
          remove.mutate(undefined, {
            onSuccess: () => {
              setConfirmRemove(false)
              toast.success('Đã gỡ email nhận thông báo')
            },
            onError: (e) => toast.error(getErrorMessage(e)),
          })
        }
      />
    </div>
  )
}
