import { useEffect } from 'react'
import { changeLanguage, currentLanguage, type Language } from '.'

/** After login, the interface takes the user's own language (app_user.language, from /api/auth/me). */
export function useProfileLanguage(language: Language | undefined): void {
  useEffect(() => {
    if (language !== undefined && language !== currentLanguage()) {
      void changeLanguage(language)
    }
  }, [language])
}
