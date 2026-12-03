import { QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { AuthProvider } from '@/auth/AuthProvider'
import { GoogleProvider } from '@/components/GoogleProvider'
import { Toaster } from '@/components/ui/sonner'
import { captureInstallPrompt, registerServiceWorker } from '@/lib/pwa'
import { queryClient } from '@/lib/queryClient'
import App from './App'
import './index.css'

// PWA (docs/sdd-pwa-push.md): SW chỉ để nhận thông báo đẩy, không cache gì
captureInstallPrompt()
registerServiceWorker()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <GoogleProvider>
        <AuthProvider>
          <App />
          <Toaster position="top-center" richColors />
        </AuthProvider>
      </GoogleProvider>
    </QueryClientProvider>
  </StrictMode>,
)
