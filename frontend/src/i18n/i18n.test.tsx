import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import dayjs from 'dayjs'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { ApiError } from '../api/client'
import { ME_KEY } from '../auth/session'
import { LanguageSwitch } from '../components/LanguageSwitch'
import i18n, { changeLanguage } from '.'
import ar from './ar.json'
import en from './en.json'
import { errorMessage } from './errorMessage'
import fr from './fr.json'
import { LocaleProvider } from './LocaleProvider'

/** All keys of a translation file, e.g. "login.title". */
function keysOf(value: object, prefix = ''): string[] {
  return Object.entries(value).flatMap(([key, child]) =>
    typeof child === 'object' && child !== null ? keysOf(child as object, `${prefix}${key}.`) : [`${prefix}${key}`],
  )
}

/** Every text of a file by key, e.g. { "login.title": "Connexion" }. */
function textsOf(value: object, prefix = ''): Record<string, string> {
  return Object.fromEntries(
    Object.entries(value).flatMap(([key, child]) =>
      typeof child === 'object' && child !== null
        ? Object.entries(textsOf(child as object, `${prefix}${key}.`))
        : [[`${prefix}${key}`, String(child)]],
    ),
  )
}

/** i18next plural forms: key_one, key_other... */
const PLURAL_KEY = /_(zero|one|two|few|many|other)$/

/** The {{placeholders}} of a text, sorted and without duplicates: "{{a}} / {{b}}" -> ["a", "b"]. */
function placeholdersOf(text: string): string[] {
  return [...new Set([...text.matchAll(/\{\{\s*([\w.]+)\s*\}\}/g)].map((match) => match[1]))].sort()
}

beforeEach(async () => {
  await changeLanguage('fr')
})

afterEach(() => cleanup()) // unmount what a test rendered

describe('language switch', () => {
  it('Arabic sets <html dir="rtl" lang="ar">, the dayjs locale and localStorage; French goes back', async () => {
    await changeLanguage('ar')
    expect(document.documentElement.dir).toBe('rtl')
    expect(document.documentElement.lang).toBe('ar')
    expect(dayjs.locale()).toBe('ar-dz')
    expect(window.localStorage.getItem('erp.language')).toBe('ar')
    expect(i18n.t('menu.sales')).toBe('المبيعات')

    await changeLanguage('fr')
    expect(document.documentElement.dir).toBe('ltr')
    expect(document.documentElement.lang).toBe('fr')
    expect(dayjs.locale()).toBe('fr')
    expect(i18n.t('menu.sales')).toBe('Ventes')
  })

  it('clicking العربية in the switch turns the page and antd to right-to-left', async () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(ME_KEY, null) // nobody logged in: the choice is not sent to the server
    render(
      <QueryClientProvider client={queryClient}>
        <LocaleProvider>
          <LanguageSwitch />
        </LocaleProvider>
      </QueryClientProvider>,
    )
    expect(document.querySelector('.ant-segmented-rtl')).toBeNull()

    await act(async () => {
      fireEvent.click(screen.getByText('العربية'))
    })

    expect(document.documentElement.dir).toBe('rtl')
    expect(document.querySelector('.ant-segmented-rtl')).not.toBeNull()
  })

  it('English sets <html lang="en" dir="ltr">, the dayjs locale en-gb (DD/MM/YYYY) and localStorage', async () => {
    await changeLanguage('ar')
    await changeLanguage('en')
    expect(document.documentElement.lang).toBe('en')
    expect(document.documentElement.dir).toBe('ltr')
    expect(dayjs.locale()).toBe('en-gb')
    expect(dayjs('2026-03-09').format('L')).toBe('09/03/2026')
    expect(window.localStorage.getItem('erp.language')).toBe('en')
    expect(i18n.t('menu.sales')).toBe('Sales')
  })

  it('the switch offers Français / English / العربية, in this order', () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(ME_KEY, null)
    render(
      <QueryClientProvider client={queryClient}>
        <LocaleProvider>
          <LanguageSwitch />
        </LocaleProvider>
      </QueryClientProvider>,
    )
    const labels = [...document.querySelectorAll('.ant-segmented-item-label')].map((item) => item.textContent)
    expect(labels).toEqual(['Français', 'English', 'العربية'])
  })

  it('fr.json, ar.json and en.json have exactly the same keys', () => {
    expect(keysOf(ar).sort()).toEqual(keysOf(fr).sort())
    expect(keysOf(en).sort()).toEqual(keysOf(fr).sort())
  })

  it('every text has the same {{placeholders}} in the three files', () => {
    const french = textsOf(fr)
    for (const [name, file] of [['ar', ar], ['en', en]] as const) {
      const texts = textsOf(file)
      // a plural form may say "one field" without {{count}} (Arabic does): count is not compared there
      const compared = (key: string, text: string) =>
        placeholdersOf(text).filter((name) => !(PLURAL_KEY.test(key) && name === 'count')).join()
      const different = Object.keys(french).filter(
        (key) => compared(key, texts[key] ?? '') !== compared(key, french[key]),
      )
      expect(different, `${name}.json`).toEqual([])
    }
  })
})

describe('API error messages', () => {
  it('are translated from the error code, with their details', async () => {
    const locked = new ApiError(423, 'ACCOUNT_LOCKED', 'x', { lockedUntil: '2026-11-12T10:15:00Z' })
    const until = dayjs('2026-11-12T10:15:00Z').format('L LT') // local time of the computer
    expect(errorMessage(i18n.t, locked)).toContain(until)

    await changeLanguage('ar')
    expect(errorMessage(i18n.t, new ApiError(401, 'INVALID_CREDENTIALS', 'x'))).toBe(ar.errors.INVALID_CREDENTIALS)
  })

  it('the login rate limit (429 TOO_MANY_ATTEMPTS) says how many minutes to wait, in French and Arabic', async () => {
    const limited = new ApiError(429, 'TOO_MANY_ATTEMPTS', 'x', { retryAfterSeconds: 300, retryAfterMinutes: 5 })
    expect(errorMessage(i18n.t, limited)).toBe(
      'Trop de tentatives de connexion depuis cet appareil ou pour cet identifiant. Réessayez dans 5 min.',
    )
    await changeLanguage('ar')
    expect(errorMessage(i18n.t, limited)).toBe(ar.errors.TOO_MANY_ATTEMPTS.replace('{{retryAfterMinutes}}', '5'))
    expect(errorMessage(i18n.t, limited)).toContain('5 دقيقة')
  })

  it('unknown codes and other errors get the generic message', () => {
    expect(errorMessage(i18n.t, new ApiError(500, 'SOMETHING_NEW', 'x'))).toBe(fr.errors.UNKNOWN)
    expect(errorMessage(i18n.t, new Error('boom'))).toBe(fr.errors.UNKNOWN)
  })
})
