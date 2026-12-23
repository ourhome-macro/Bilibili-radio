import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { invoke, isTauri } from '@tauri-apps/api/core'
import { configureApiBaseUrl } from '@/api/client'
import { connectSession } from './runtime'

vi.mock('@tauri-apps/api/core', () => ({ invoke: vi.fn(), isTauri: vi.fn() }))

const endpoint = 'http://127.0.0.1:50327'
const session = { authenticated: true, oidcEnabled: false }
const request = vi.fn()

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('fetch', request)
  request.mockReset().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: session }) })
  vi.mocked(isTauri).mockReturnValue(true)
  vi.mocked(invoke).mockReset().mockResolvedValue(endpoint)
})

afterEach(() => {
  configureApiBaseUrl(null)
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

it('waits for the real port, and recovers from the first connection failure without a click', async () => {
  vi.mocked(invoke).mockRejectedValueOnce('not ready')
  request.mockRejectedValueOnce(new TypeError('Failed to fetch'))
  const pending = connectSession()
  await vi.advanceTimersByTimeAsync(90)
  expect(request).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(300)
  await expect(pending).resolves.toEqual(session)
  expect(request.mock.calls.map(call => call[0])).toEqual(Array(2).fill(`${endpoint}/api/session/me`))
})

it('bounds startup retries and reacquires the endpoint on manual recovery', async () => {
  vi.mocked(invoke).mockRejectedValue('not ready')
  const pending = expect(connectSession()).rejects.toThrow('本地播放服务')
  await vi.runAllTimersAsync()
  await pending
  expect(invoke).toHaveBeenCalledTimes(4)
  expect(request).not.toHaveBeenCalled()
  vi.mocked(invoke).mockResolvedValue(endpoint)
  await expect(connectSession()).resolves.toEqual(session)
})

it('does not retry an authorization rejection or reroute web sessions to loopback', async () => {
  request.mockResolvedValueOnce({ ok: false, status: 403, json: async () => ({ success: false }) })
  await expect(connectSession()).rejects.toMatchObject({ status: 403 })
  expect(request).toHaveBeenCalledTimes(1)
  configureApiBaseUrl(null)
  vi.mocked(isTauri).mockReturnValue(false)
  await expect(connectSession()).resolves.toEqual(session)
  expect(request.mock.calls[1][0]).toBe('/api/session/me')
  expect(invoke).toHaveBeenCalledTimes(1)
})
