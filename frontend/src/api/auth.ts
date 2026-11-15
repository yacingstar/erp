/** The /api/auth endpoints (see AuthController.java in the backend). */
import type { Language } from '../i18n'
import { api, ApiError, forgetCsrf, refreshCsrf } from './client'

export interface Company {
  id: number
  legalName: string
  tradeName: string | null
  currency: string
}

export interface Depot {
  id: number
  code: string
  name: string
}

/** Answer of GET /api/auth/me (also of login, select-company and PUT me/language). */
export interface Me {
  user: {
    id: number
    fullName: string
    phone: string | null
    email: string | null
    language: Language
    owner: boolean
    /** logged in with a temporary password (created / reset by a manager): only the "choose your password" page */
    mustChangePassword: boolean
  }
  tenant: { id: number; name: string; subscriptionEndsOn: string }
  /** null until the user has picked a company */
  currentCompany: Company | null
  /** companies the user may switch to */
  companies: Company[]
  /** depots of the current company the user may work in */
  depots: Depot[]
  /** permission codes in the current company, e.g. "sales.create" (empty without a company) */
  permissions: string[]
}

/** Who is logged in, or null if nobody (401 is a normal answer here, not an error). */
export async function getMe(signal?: AbortSignal): Promise<Me | null> {
  try {
    return await api.get<Me>('/auth/me', { redirectOn401: false, signal })
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) return null
    throw error
  }
}

/** `language` = the language of the login page: the backend saves it as the user's language after a good login. */
export async function login(loginValue: string, password: string, language?: Language): Promise<Me> {
  // a wrong password is a 401 too: show the message, do not "redirect to the login page"
  const me = await api.post<Me>('/auth/login', { login: loginValue, password, language }, { redirectOn401: false })
  await refreshCsrf() // the server issued a new CSRF token with the new session
  return me
}

export async function logout(): Promise<void> {
  try {
    await api.post('/auth/logout', undefined, { redirectOn401: false })
  } finally {
    forgetCsrf() // the server deleted the token
  }
}

export function selectCompany(companyId: number): Promise<Me> {
  return api.post<Me>('/auth/select-company', { companyId })
}

export function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  return api.post('/auth/change-password', { currentPassword, newPassword })
}

export function saveMyLanguage(language: Language): Promise<Me> {
  return api.put<Me>('/auth/me/language', { language })
}
