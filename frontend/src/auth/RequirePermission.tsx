import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Outlet, useNavigate } from 'react-router'
import { useSession } from './session'

/**
 * Route guard (inside <RequireCompany>): the pages below need this exact permission, otherwise "Accès refusé".
 * Typing the URL of a screen without permission lands here; the menu already hides it, and the backend checks
 * every call again.
 */
export function RequirePermission({ code }: { code: string }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { hasPermission } = useSession()
  if (!hasPermission(code)) {
    return (
      <Result
        status="403"
        title={t('forbidden.title')}
        subTitle={t('forbidden.text')}
        extra={<Button onClick={() => void navigate('/app')}>{t('common.backHome')}</Button>}
      />
    )
  }
  return <Outlet />
}
