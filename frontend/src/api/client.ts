/**
 * The ONE way the SPA talks to the backend. Every screen uses `api.get / post / put / patch / delete`.
 *
 * What it does for every call:
 *  - URL: '/api' + path. Same origin (Vite proxies /api in dev, Nginx in production), cookies sent
 *    (credentials 'same-origin'): the SESSION cookie identifies the logged-in user.
 *  - JSON in and out. A FormData body (file upload, `api.upload`) is sent as multipart: the browser sets the
 *    Content-Type itself (with the boundary).
 *  - CSRF: for POST/PUT/PATCH/DELETE it adds the CSRF header. The token is fetched once from GET /api/auth/csrf
 *    and kept in memory; refreshCsrf() gets a new one (after login), forgetCsrf() drops it (after logout).
 *    If the server answers 403 CSRF_INVALID (token expired or replaced), the token is refreshed and the call is
 *    retried ONCE.
 *  - Errors: always thrown as an ApiError {status, code, message, details} (the JSON error body of the backend).
 *    No network: code NETWORK_ERROR (status 0). A body that is not our JSON error: code HTTP_ERROR, with the
 *    backend's request id (response header X-Request-Id, when there is one) as details.reference, so the user can
 *    still give a reference to support. Our JSON errors carry it themselves (500 INTERNAL_ERROR).
 *  - 401 (not logged in / session ended): the "unauthorized handler" is called (it sends the user to the login
 *    page, see main.tsx), except when the call says `redirectOn401: false` (the login call itself, and /me which
 *    simply answers "nobody is logged in").
 */

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly details: Record<string, unknown>

  constructor(status: number, code: string, message: string, details: Record<string, unknown> = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.details = details
  }
}

export interface RequestOptions {
  /** false = a 401 is just thrown, the user is NOT sent to the login page. Default true. */
  redirectOn401?: boolean
  /** To cancel the call (TanStack Query passes one to every query function). */
  signal?: AbortSignal
}

type Method = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

interface CsrfToken {
  headerName: string
  token: string
}

const BASE_URL = '/api'

// ---------- CSRF token ----------

/** The token being fetched or already fetched; null = fetch it at the next POST/PUT/PATCH/DELETE. */
let csrfToken: Promise<CsrfToken> | null = null

function getCsrfToken(): Promise<CsrfToken> {
  if (csrfToken === null) {
    const pending = fetchJson<CsrfToken>('GET', '/auth/csrf', undefined, {})
    csrfToken = pending
    pending.catch(() => {
      if (csrfToken === pending) csrfToken = null // failed: try again next time
    })
  }
  return csrfToken
}

/** Fetches a NEW token now (the server issues a new one at login). */
export function refreshCsrf(): Promise<CsrfToken> {
  csrfToken = null
  return getCsrfToken()
}

/** Drops the token (the server deletes it at logout); the next call that needs one fetches it. */
export function forgetCsrf(): void {
  csrfToken = null
}

// ---------- 401 ----------

let unauthorizedHandler: () => void = () => {}

/** Called on every 401 (except for calls made with redirectOn401: false). Set once at start-up. */
export function setUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler
}

// ---------- requests ----------

async function toApiError(response: Response): Promise<ApiError> {
  try {
    const body: unknown = await response.json()
    if (typeof body === 'object' && body !== null && typeof (body as { code?: unknown }).code === 'string') {
      const { code, message, details } = body as { code: string; message?: string; details?: Record<string, unknown> }
      return new ApiError(response.status, code, message ?? code, details ?? {})
    }
  } catch {
    // not JSON (e.g. an HTML error page of a proxy)
  }
  const reference = response.headers.get('X-Request-Id')
  return new ApiError(response.status, 'HTTP_ERROR', `HTTP ${response.status}`, reference ? { reference } : {})
}

async function send(method: Method, path: string, body: unknown, options: RequestOptions): Promise<Response> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  const isForm = body instanceof FormData
  if (body !== undefined && !isForm) headers['Content-Type'] = 'application/json'
  if (method !== 'GET') {
    const csrf = await getCsrfToken()
    headers[csrf.headerName] = csrf.token
  }
  try {
    return await fetch(BASE_URL + path, {
      method,
      headers,
      credentials: 'same-origin',
      body: body === undefined ? undefined : isForm ? body : JSON.stringify(body),
      signal: options.signal,
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error // cancelled: not an error to show
    throw new ApiError(0, 'NETWORK_ERROR', 'Network error')
  }
}

/** Sends the request, reads the JSON answer (undefined for 204), turns any error into an ApiError. */
async function fetchJson<T>(method: Method, path: string, body: unknown, options: RequestOptions): Promise<T> {
  let response = await send(method, path, body, options)

  if (response.status === 403 && method !== 'GET') {
    const error = await toApiError(response)
    if (error.code !== 'CSRF_INVALID') throw error
    await refreshCsrf() // token expired / replaced: get a new one and retry once
    response = await send(method, path, body, options)
  }

  if (response.ok) {
    const text = response.status === 204 ? '' : await response.text()
    return (text === '' ? undefined : JSON.parse(text)) as T
  }

  const error = await toApiError(response)
  if (response.status === 401 && options.redirectOn401 !== false) {
    unauthorizedHandler()
  }
  throw error
}

export const api = {
  get: <T>(path: string, options: RequestOptions = {}) => fetchJson<T>('GET', path, undefined, options),
  post: <T = void>(path: string, body?: unknown, options: RequestOptions = {}) =>
    fetchJson<T>('POST', path, body, options),
  /** POST of a multipart form (file upload): `const form = new FormData(); form.append('file', file)`. */
  upload: <T = void>(path: string, form: FormData, options: RequestOptions = {}) =>
    fetchJson<T>('POST', path, form, options),
  put: <T = void>(path: string, body?: unknown, options: RequestOptions = {}) =>
    fetchJson<T>('PUT', path, body, options),
  patch: <T = void>(path: string, body?: unknown, options: RequestOptions = {}) =>
    fetchJson<T>('PATCH', path, body, options),
  delete: <T = void>(path: string, options: RequestOptions = {}) =>
    fetchJson<T>('DELETE', path, undefined, options),
}
