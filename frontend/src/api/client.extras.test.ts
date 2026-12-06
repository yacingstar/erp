import { afterEach, describe, expect, it, vi } from 'vitest'
import { fakeBackend, jsonResponse } from '../test/render'
import { login } from './auth'
import { api, ApiError } from './client'
import i18n, { changeLanguage } from '../i18n'
import { errorMessage, isServerUnavailable } from '../i18n/errorMessage'

afterEach(async () => {
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

describe('upload (multipart)', () => {
  it('sends the FormData as it is, without a JSON Content-Type, with the CSRF header', async () => {
    const seen: { headers: HeadersInit | undefined; body: unknown }[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (url: string, init: RequestInit = {}) => {
        if (url === '/api/auth/csrf') return jsonResponse(200, { headerName: 'X-XSRF-TOKEN', token: 'tok' })
        seen.push({ headers: init.headers, body: init.body })
        return jsonResponse(200, { ok: true })
      }),
    )
    const form = new FormData()
    form.append('file', new File(['abc'], 'produits.csv'))

    await expect(api.upload('/masterdata/import/products?mode=preview', form)).resolves.toEqual({ ok: true })

    expect(seen).toHaveLength(1)
    expect(seen[0].body).toBe(form)
    const headers = seen[0].headers as Record<string, string>
    expect(headers['X-XSRF-TOKEN']).toBe('tok')
    expect(headers['Content-Type']).toBeUndefined() // the browser adds multipart/form-data; boundary=...
  })

  it('JSON bodies still get their Content-Type', async () => {
    const calls = fakeBackend(() => [200, {}])
    await api.post('/things', { a: 1 })
    expect(calls[0].body).toEqual({ a: 1 })
  })
})

describe('login', () => {
  it('sends the language of the login page in the body', async () => {
    const calls = fakeBackend(() => [200, { user: {} }])
    await login('0550000001', 'secret', 'ar')
    const call = calls.find((c) => c.url === '/api/auth/login')
    expect(call?.body).toEqual({ login: '0550000001', password: 'secret', language: 'ar' })
  })
})

describe('server unavailable', () => {
  const html = (status: number) => new Response('<html>Bad gateway</html>', { status, headers: { 'Content-Type': 'text/html' } })

  it.each([502, 503, 504])('HTTP %i from a proxy (not our JSON) shows "Serveur indisponible"', async (status) => {
    fakeBackend(() => html(status))
    const error = await api.get('/things').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(isServerUnavailable(error)).toBe(true)
    expect(errorMessage(i18n.t, error)).toBe('Serveur indisponible, réessayez dans un instant.')
  })

  it('no network (NETWORK_ERROR) shows the same message, in Arabic too', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new TypeError('Failed to fetch'))))
    const error = await api.get('/things').catch((e: unknown) => e)
    expect(error).toMatchObject({ code: 'NETWORK_ERROR' })
    expect(errorMessage(i18n.t, error)).toBe('Serveur indisponible, réessayez dans un instant.')

    await changeLanguage('ar')
    expect(errorMessage(i18n.t, error)).toBe('الخادم غير متاح، أعد المحاولة بعد قليل.')
  })

  it('other errors are not "unavailable": our own JSON 5xx, a plain 500 page, a 404', async () => {
    expect(isServerUnavailable(new ApiError(503, 'SOMETHING_NEW', 'x'))).toBe(false) // our JSON error: its own code
    expect(isServerUnavailable(new ApiError(500, 'HTTP_ERROR', 'x'))).toBe(false)
    expect(isServerUnavailable(new ApiError(404, 'NOT_FOUND', 'x'))).toBe(false)
    expect(isServerUnavailable(new Error('boom'))).toBe(false)
    expect(errorMessage(i18n.t, new ApiError(500, 'HTTP_ERROR', 'x'))).toBe("Une erreur inattendue s'est produite. Réessayez.")
  })
})

describe('error reference (request id)', () => {
  it('a non-JSON error keeps the X-Request-Id header as details.reference', async () => {
    fakeBackend(
      () => new Response('<html>Internal error</html>', { status: 500, headers: { 'X-Request-Id': 'K7Q2M9XA4TZB' } }),
    )
    const error = await api.get('/things').catch((e: unknown) => e)
    expect(error).toMatchObject({ status: 500, code: 'HTTP_ERROR', details: { reference: 'K7Q2M9XA4TZB' } })
    expect(errorMessage(i18n.t, error)).toBe("Une erreur inattendue s'est produite. Réessayez. Réf. : K7Q2M9XA4TZB")
  })

  it('without the header, no reference', async () => {
    fakeBackend(() => new Response('<html>Bad Gateway</html>', { status: 500 }))
    const error = await api.get('/things').catch((e: unknown) => e)
    expect(error).toMatchObject({ code: 'HTTP_ERROR', details: {} })
    expect(errorMessage(i18n.t, error)).toBe("Une erreur inattendue s'est produite. Réessayez.")
  })

  it('INTERNAL_ERROR from the backend shows its message + the reference (fr and ar)', async () => {
    const error = new ApiError(500, 'INTERNAL_ERROR', 'x', { reference: 'ABC123DEF456' })
    expect(errorMessage(i18n.t, error)).toBe(
      "Une erreur inattendue s'est produite. Réessayez ; si elle revient, donnez la référence au support. Réf. : ABC123DEF456",
    )
    await changeLanguage('ar')
    expect(errorMessage(i18n.t, error)).toBe(
      'حدث خطأ غير متوقع. حاول مرة أخرى؛ وإذا تكرر، أعطِ المرجع لفريق الدعم. المرجع: ABC123DEF456',
    )
  })

  it('any code (here an unknown one) gets the reference; an empty reference is ignored', () => {
    expect(errorMessage(i18n.t, new ApiError(500, 'SOMETHING_NEW', 'x', { reference: 'R1' }))).toBe(
      "Une erreur inattendue s'est produite. Réessayez. Réf. : R1",
    )
    expect(errorMessage(i18n.t, new ApiError(409, 'INTERNAL_ERROR', 'x', { reference: '  ' }))).toBe(
      "Une erreur inattendue s'est produite. Réessayez ; si elle revient, donnez la référence au support.",
    )
  })
})
