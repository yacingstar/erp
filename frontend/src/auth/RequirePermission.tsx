import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Outlet, useNavigate } from 'react-router'
import { useSession } from './session'

/**
 * Route guard (inside <RequireCompany>): the pages below need this exact permission, otherwise "Accès refusé".
 * Typing the URL of a screen without permission lands here; the menu already hides it, and the backend checks
 * every call again. `anyOf`: one of these codes is enough (Caisses: treasury.view OR treasury.cash_session).
 */
export function RequirePermission({ code, anyOf }: { code?: string; anyOf?: readonly string[] }) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { hasPermission } = useSession()
  const allowed = anyOf !== undefined ? anyOf.some(hasPermission) : code !== undefined && hasPermission(code)
  if (!allowed) {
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
