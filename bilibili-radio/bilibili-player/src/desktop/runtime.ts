import { invoke, isTauri } from '@tauri-apps/api/core'
import { ApiError, configureApiBaseUrl, fetchAppSession } from '@/api/client'
import type { AppSession } from '@/types'

export function isDesktopRuntime(): boolean {
  return isTauri() || window.location.hostname === 'tauri.localhost' || window.location.protocol === 'tauri:'
}

export async function connectSession(): Promise<AppSession> {
  if (!isDesktopRuntime()) return fetchAppSession()
  const delays = [100, 250, 500]
  for (let attempt = 0; ; attempt++) {
    try {
      const endpoint = await invoke<string>('desktop_backend_endpoint')
      if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(endpoint)) throw new Error('本地服务地址无效')
      configureApiBaseUrl(endpoint)
      return await fetchAppSession(AbortSignal.timeout(3000))
    } catch (error) {
      if (error instanceof ApiError && error.status < 500) throw error
      if (attempt >= delays.length) throw new Error('本地播放服务暂未响应，正在自动重连。')
      await new Promise(resolve => setTimeout(resolve, delays[attempt]))
    }
  }
}
