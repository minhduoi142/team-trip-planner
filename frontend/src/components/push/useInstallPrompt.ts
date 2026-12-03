import { useEffect, useState } from 'react'
import { canPromptInstall, isStandalone, onInstallAvailabilityChange, promptInstall } from '@/lib/pwa'

/** Trạng thái "cài được không" (Chrome/Edge bắn beforeinstallprompt) + đã chạy như app chưa. */
export function useInstallPrompt() {
  const [available, setAvailable] = useState(canPromptInstall)
  const [standalone, setStandalone] = useState(isStandalone)
  useEffect(
    () =>
      onInstallAvailabilityChange(() => {
        setAvailable(canPromptInstall())
        setStandalone(isStandalone())
      }),
    [],
  )
  return { available, standalone, install: promptInstall }
}
