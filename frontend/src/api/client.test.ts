import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { login } from './auth'
import { api, ApiError, forgetCsrf, setUnauthorizedHandler } from './client'

/** A fake backend: answers each fetch with `respond(method, url)` and records every call. */
function fakeBackend(respond: (method: string, url: string) => Response) {
  const calls: { method: string; url: string; headers: Record<string, string> }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      const method = init.method ?? 'GET'
      calls.push({ method, url, headers: (init.headers ?? {}) as Record<string, string> })
      return respond(method, url)
    }),
  )
  return calls
}

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

/** /api/auth/csrf gives token-1, then token-2, ... */
function csrfTokens() {
  let issued = 0
  return () => json(200, { headerName: 'X-XSRF-TOKEN', token: `token-${++issued}` })
}

beforeEach(() => {
  forgetCsrf()
  setUnauthorizedHandler(() => {})
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('CSRF', () => {
  it('fetches the token once and sends it on every POST/PUT/DELETE, never on GET', async () => {
    const csrf = csrfTokens()
    const calls = fakeBackend((_method, url) => (url === '/api/auth/csrf' ? csrf() : json(200, { ok: true })))

    await api.get('/things')
    await api.post('/things', { name: 'a' })
    await api.put('/things/1', { name: 'b' })
    await api.delete('/things/1')

    expect(calls.filter((c) => c.url === '/api/auth/csrf')).toHaveLength(1)
    const get = calls.find((c) => c.method === 'GET' && c.url === '/api/things')!
    expect(get.headers['X-XSRF-TOKEN']).toBeUndefined()
    for (const method of ['POST', 'PUT', 'DELETE']) {
      const call = calls.find((c) => c.method === method)!
      expect(call.headers['X-XSRF-TOKEN']).toBe('token-1')
    }
  })

  it('on CSRF_INVALID gets a new token and retries once', async () => {
    const csrf = csrfTokens()
    let posts = 0
    const calls = fakeBackend((_method, url) => {
      if (url === '/api/auth/csrf') return csrf()
      posts++
      return posts === 1 ? json(403, { code: 'CSRF_INVALID', message: 'expired' }) : json(200, { saved: true })
    })

    const result = await api.post<{ saved: boolean }>('/things', {})

    expect(result).toEqual({ saved: true })
    const sent = calls.filter((c) => c.url === '/api/things').map((c) => c.headers['X-XSRF-TOKEN'])
    expect(sent).toEqual(['token-1', 'token-2'])
  })

  it('retries only once: a second CSRF_INVALID is thrown', async () => {
    const csrf = csrfTokens()
    const calls = fakeBackend((_method, url) =>
      url === '/api/auth/csrf' ? csrf() : json(403, { code: 'CSRF_INVALID', message: 'expired' }),
    )

    await expect(api.post('/things', {})).rejects.toMatchObject({ code: 'CSRF_INVALID', status: 403 })
    expect(calls.filter((c) => c.url === '/api/things')).toHaveLength(2)
  })

  it('another 403 is not retried', async () => {
    const csrf = csrfTokens()
    const calls = fakeBackend((_method, url) =>
      url === '/api/auth/csrf' ? csrf() : json(403, { code: 'FORBIDDEN', message: 'no' }),
    )

    await expect(api.post('/things', {})).rejects.toMatchObject({ code: 'FORBIDDEN' })
    expect(calls.filter((c) => c.url === '/api/things')).toHaveLength(1)
  })

  it('after login the next call uses the new token', async () => {
    const csrf = csrfTokens()
    const calls = fakeBackend((_method, url) => (url === '/api/auth/csrf' ? csrf() : json(200, {})))

    await login('0550000001', 'secret')
    await api.post('/things', {})

    const sent = calls.filter((c) => c.method === 'POST').map((c) => [c.url, c.headers['X-XSRF-TOKEN']])
    expect(sent).toEqual([
      ['/api/auth/login', 'token-1'],
      ['/api/things', 'token-2'],
    ])
  })
})

describe('errors', () => {
  it('become an ApiError with code, message and details', async () => {
    fakeBackend(() =>
      json(423, { code: 'ACCOUNT_LOCKED', message: 'Compte bloqué', details: { lockedUntil: '2026-11-12T10:15:00Z' } }),
    )

    const error = await api.get('/things').catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 423,
      code: 'ACCOUNT_LOCKED',
      message: 'Compte bloqué',
      details: { lockedUntil: '2026-11-12T10:15:00Z' },
    })
  })

  it('a body that is not our JSON gives HTTP_ERROR, no network gives NETWORK_ERROR', async () => {
    fakeBackend(() => new Response('<html>Bad Gateway</html>', { status: 502 }))
    await expect(api.get('/things')).rejects.toMatchObject({ status: 502, code: 'HTTP_ERROR' })

    vi.stubGlobal('fetch', vi.fn(() => Promise.reject(new TypeError('Failed to fetch'))))
    await expect(api.get('/things')).rejects.toMatchObject({ status: 0, code: 'NETWORK_ERROR' })
  })
})

describe('401', () => {
  it('sends the user to the login page (unauthorized handler) on any call', async () => {
    const goToLogin = vi.fn()
    setUnauthorizedHandler(goToLogin)
    fakeBackend(() => json(401, { code: 'UNAUTHENTICATED', message: 'Connexion requise.' }))

    await expect(api.get('/sales')).rejects.toMatchObject({ code: 'UNAUTHENTICATED' })

    expect(goToLogin).toHaveBeenCalledTimes(1)
  })

  it('not on the login call itself (a wrong password is just a message)', async () => {
    const goToLogin = vi.fn()
    setUnauthorizedHandler(goToLogin)
    const csrf = csrfTokens()
    fakeBackend((_method, url) =>
      url === '/api/auth/csrf' ? csrf() : json(401, { code: 'INVALID_CREDENTIALS', message: 'Identifiant...' }),
    )

    await expect(login('0550000001', 'wrong')).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' })

    expect(goToLogin).not.toHaveBeenCalled()
  })
})
