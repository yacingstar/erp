/**
 * Translations (i18next + react-i18next). Every visible text goes through t('key'); the texts live in fr.json
 * and ar.json (same keys in both files, checked by a test).
 *
 * When the language changes, everything follows it in ONE place (the 'languageChanged' listener below):
 *  - <html lang dir>: "ar" + "rtl" for Arabic, "fr" + "ltr" for French;
 *  - dayjs (dates, month names of the antd date picker): locale "ar-dz" or "fr";
 *  - localStorage, so the login page opens in the last language used on this computer.
 * The antd locale and direction follow it too, in LocaleProvider.tsx.
 *
 * Where the language comes from: before login, localStorage (default French); after login, the user's own
 * language from /api/auth/me (see useProfileLanguage.ts), saved on the server when the user switches.
 */
import i18n from 'i18next'
import { initReactI18next } from 'react-i18next'
import dayjs from 'dayjs'
import localizedFormat from 'dayjs/plugin/localizedFormat'
import 'dayjs/locale/fr'
import 'dayjs/locale/ar-dz'
import fr from './fr.json'
import ar from './ar.json'

export const LANGUAGES = ['fr', 'ar'] as const
export type Language = (typeof LANGUAGES)[number]

const STORAGE_KEY = 'erp.language'
const DEFAULT_LANGUAGE: Language = 'fr'

export function isLanguage(value: unknown): value is Language {
  return value === 'fr' || value === 'ar'
}

export function directionOf(language: Language): 'ltr' | 'rtl' {
  return language === 'ar' ? 'rtl' : 'ltr'
}

/** The language i18next uses now, as one of ours. */
export function currentLanguage(): Language {
  return isLanguage(i18n.language) ? i18n.language : DEFAULT_LANGUAGE
}

/** localStorage can be missing or throw (private window, blocked storage): never let that break the app. */
function readStoredLanguage(): Language {
  try {
    const stored = window.localStorage.getItem(STORAGE_KEY)
    return isLanguage(stored) ? stored : DEFAULT_LANGUAGE
  } catch {
    return DEFAULT_LANGUAGE
  }
}

function storeLanguage(language: Language): void {
  try {
    window.localStorage.setItem(STORAGE_KEY, language)
  } catch {
    // not stored: the next visit simply starts in French
  }
}

/** Applies a language to everything outside React: the <html> element, dayjs and localStorage. */
function applyLanguage(language: Language): void {
  document.documentElement.lang = language
  document.documentElement.dir = directionOf(language)
  dayjs.locale(language === 'ar' ? 'ar-dz' : 'fr')
  storeLanguage(language)
}

dayjs.extend(localizedFormat) // formats like 'L LT' (date + time in the local style)

i18n.on('languageChanged', (language) => applyLanguage(isLanguage(language) ? language : DEFAULT_LANGUAGE))

void i18n.use(initReactI18next).init({
  resources: {
    fr: { translation: fr },
    ar: { translation: ar },
  },
  lng: readStoredLanguage(),
  fallbackLng: DEFAULT_LANGUAGE,
  supportedLngs: LANGUAGES,
  initAsync: false, // resources are bundled: ready immediately, no flash of untranslated keys
  interpolation: { escapeValue: false }, // React already escapes
})

/** Switches the interface language (the listener above does the rest). */
export function changeLanguage(language: Language): Promise<unknown> {
  return i18n.changeLanguage(language)
}

export default i18n
