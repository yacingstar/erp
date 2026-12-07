import { App, Segmented } from 'antd'
import { useTranslation } from 'react-i18next'
import { useSwitchLanguage } from '../auth/actions'
import { currentLanguage, type Language } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'

/** Français / English / العربية switch (each language written in itself). Logged in: the choice is also saved as the user's language. */
export function LanguageSwitch() {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const switchLanguage = useSwitchLanguage()

  return (
    <Segmented<Language>
      aria-label={t('language.label')}
      value={currentLanguage()}
      onChange={(language) =>
        switchLanguage.mutate(language, { onError: (error) => void message.error(errorMessage(t, error)) })
      }
      options={[
        { label: t('language.fr'), value: 'fr' },
        { label: t('language.en'), value: 'en' },
        { label: t('language.ar'), value: 'ar' },
      ]}
    />
  )
}
