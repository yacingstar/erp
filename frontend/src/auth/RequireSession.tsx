import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Navigate, Outlet } from 'react-router'
import { FullPageSpin } from '../components/FullPageSpin'
import { errorMessage } from '../i18n/errorMessage'
import { useProfileLanguage } from '../i18n/useProfileLanguage'
import { useAuth } from './session'

/** Route guard: the pages below need a logged-in user, otherwise -> /login. */
export function RequireSession() {
  const { t } = useTranslation()
  const { me, isPending, error, refetch } = useAuth()
  useProfileLanguage(me?.user.language)

  if (isPending) return <FullPageSpin />
  if (error) {
    // e.g. the server cannot be reached: say so, do not pretend the user is logged out
    return (
      <Result
        status="error"
        title={errorMessage(t, error)}
        extra={<Button onClick={() => void refetch()}>{t('common.retry')}</Button>}
      />
    )
  }
  if (me === null) return <Navigate to="/login" replace />
  return <Outlet />
}
