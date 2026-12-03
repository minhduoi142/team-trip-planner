import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useState } from 'react'
import { pushApi } from '@/api/push'
import { useAuth } from '@/auth/useAuth'
import { clearAppBadge } from '@/lib/pwa'
import { currentSubscription, disableThisDevice, enableThisDevice, syncThisDevice } from '@/lib/pushDevice'
import { computePushState, type PushDeviceState } from '@/lib/pushState'

export const pushKeys = {
  config: ['push', 'config'] as const,
  devices: ['push', 'devices'] as const,
}

/** Máy chủ có bật Web Push không + khoá VAPID. Gần như không đổi → không poll. */
export function usePushConfig(enabled = true) {
  return useQuery({
    queryKey: pushKeys.config,
    queryFn: pushApi.config,
    enabled,
    staleTime: Infinity,
    refetchInterval: false,
  })
}

/** Các thiết bị của tôi đang nhận thông báo. Chỉ đổi khi mình bấm → không poll. */
export function usePushDevices(enabled = true) {
  return useQuery({
    queryKey: pushKeys.devices,
    queryFn: pushApi.devices,
    enabled,
    refetchInterval: false,
  })
}

/** Trạng thái thiết bị này; gọi {@code refresh} sau khi bật/tắt. */
export function usePushDeviceState() {
  const [state, setState] = useState<PushDeviceState | null>(null)
  const refresh = useCallback(
    () =>
      currentSubscription()
        .catch(() => null)
        .then((subscription) => setState(computePushState(subscription !== null))),
    [],
  )
  useEffect(() => {
    let active = true
    const load = () =>
      currentSubscription()
        .catch(() => null)
        .then((subscription) => {
          if (active) setState(computePushState(subscription !== null))
        })
    void load()
    // Người dùng có thể đổi quyền trong cài đặt trình duyệt rồi quay lại
    const onVisible = () => document.visibilityState === 'visible' && void load()
    document.addEventListener('visibilitychange', onVisible)
    return () => {
      active = false
      document.removeEventListener('visibilitychange', onVisible)
    }
  }, [])
  return { state, refresh }
}

export function useEnablePush() {
  const queryClient = useQueryClient()
  const { user } = useAuth()
  return useMutation({
    mutationFn: async () => {
      const config = await queryClient.fetchQuery({ queryKey: pushKeys.config, queryFn: pushApi.config })
      if (!user) throw new Error('Bạn cần đăng nhập')
      return enableThisDevice(config, user.id)
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: pushKeys.devices }),
  })
}

/** Tắt thiết bị này. */
export function useDisablePush() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: () => disableThisDevice(),
    onSettled: () => queryClient.invalidateQueries({ queryKey: pushKeys.devices }),
  })
}

/** Gỡ 1 thiết bị khác trong danh sách. */
export function useRemovePushDevice() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: number) => pushApi.remove(id),
    onSettled: () => queryClient.invalidateQueries({ queryKey: pushKeys.devices }),
  })
}

export function useTestPush() {
  return useMutation({ mutationFn: () => pushApi.test() })
}

/**
 * Mỗi lần app mở khi đã đăng nhập: đồng bộ đăng ký (không bao giờ tự xin quyền), và xoá số đỏ trên biểu tượng khi
 * người dùng mở / quay lại app.
 */
export function usePushStartupSync() {
  const { status, user } = useAuth()
  const userId = user?.id
  useEffect(() => {
    if (status !== 'authenticated' || userId == null) return
    let cancelled = false
    pushApi
      .config()
      .then((config) => (cancelled ? undefined : syncThisDevice(config, userId)))
      .catch(() => undefined)
    return () => {
      cancelled = true
    }
  }, [status, userId])

  useEffect(() => {
    clearAppBadge()
    const onVisible = () => document.visibilityState === 'visible' && clearAppBadge()
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [])
}
