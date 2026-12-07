import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { App as AntApp, ConfigProvider } from 'antd'
import arEG from 'antd/locale/ar_EG'
import enGB from 'antd/locale/en_GB'
import frFR from 'antd/locale/fr_FR'
import type { Locale } from 'antd/es/locale'
import { directionOf, isLanguage, type Language } from '.'

const ANTD_LOCALES: Record<Language, Locale> = { fr: frFR, ar: arEG, en: enGB }

/**
 * antd follows the current language: its own texts (locale: fr_FR, ar_EG, en_GB) and the direction (rtl for Arabic).
 * useTranslation() re-renders this component when the language changes.
 * <AntApp> gives message / notification / modal that use this locale and direction (App.useApp()).
 */
export function LocaleProvider({ children }: { children: ReactNode }) {
  const { i18n } = useTranslation()
  const language = isLanguage(i18n.language) ? i18n.language : 'fr'

  return (
    <ConfigProvider locale={ANTD_LOCALES[language]} direction={directionOf(language)}>
      <AntApp>{children}</AntApp>
    </ConfigProvider>
  )
}
