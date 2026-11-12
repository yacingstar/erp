import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Navigate, useNavigate, useParams } from 'react-router'
import { useSession } from '../auth/session'
import { canSeeArea, MENU_AREAS } from '../layout/menu'

/**
 * Placeholder for the areas that have no screen yet (/app/sales, /app/stock, ...). It also shows how a page checks
 * the user's permissions: typing the URL of an area without permission shows "access denied".
 */
export default function AreaPlaceholderPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { area: areaKey } = useParams()
  const { me } = useSession()

  const area = MENU_AREAS.find((candidate) => candidate.key === areaKey && candidate.key !== 'dashboard')
  if (area === undefined) return <Navigate to="/app" replace />

  const back = <Button onClick={() => void navigate('/app')}>{t('common.backHome')}</Button>
  if (!canSeeArea(area, me.permissions)) {
    return <Result status="403" title={t('forbidden.title')} subTitle={t('forbidden.text')} extra={back} />
  }
  return <Result status="info" title={t(area.labelKey)} subTitle={t('comingSoon.text')} extra={back} />
}
