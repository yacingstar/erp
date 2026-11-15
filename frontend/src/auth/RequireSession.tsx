import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Navigate, Outlet, useLocation } from 'react-router'
import { FullPageSpin } from '../components/FullPageSpin'
import { errorMessage } from '../i18n/errorMessage'
import { useProfileLanguage } from '../i18n/useProfileLanguage'
import { CHOOSE_PASSWORD_PATH, returnState } from './returnTo'
import { useAuth } from './session'

/**
 * Route guard: the pages below need a logged-in user, otherwise -> /login.
 * A user with a temporary password (me.user.mustChangePassword) is sent to /choose-password, whatever page was asked:
 * nothing else is reachable until the password is changed (the backend refuses the other calls anyway:
 * 403 PASSWORD_CHANGE_REQUIRED).
 */
export function RequireSession() {
  const { t } = useTranslation()
  const location = useLocation()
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
  // remember the /app URL that was asked: the login page sends the user back to it
  if (me === null) return <Navigate to="/login" replace state={returnState(location)} />
  if (me.user.mustChangePassword && location.pathname !== CHOOSE_PASSWORD_PATH) {
    return <Navigate to={CHOOSE_PASSWORD_PATH} replace state={returnState(location)} />
  }
  if (!me.user.mustChangePassword && location.pathname === CHOOSE_PASSWORD_PATH) {
    return <Navigate to="/app" replace />
  }
  return <Outlet />
}
