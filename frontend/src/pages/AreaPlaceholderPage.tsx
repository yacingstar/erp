import { Button, Result } from 'antd'
import { useTranslation } from 'react-i18next'
import { Navigate, useLocation, useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { canSeeArea, MENU_AREAS, visibleEntries } from '../layout/menu'

/**
 * Page of an area URL (/app/sales, /app/masterdata...). An area with screens redirects to its first screen; the
 * others (no screen yet) say "à venir". It also shows how a page checks
 * the user's permissions: typing the URL of an area without permission shows "access denied".
 */
export default function AreaPlaceholderPage() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const { me } = useSession()
  const areaKey = pathname.split('/')[2] // /app/<area>

  const area = MENU_AREAS.find((candidate) => candidate.key === areaKey && candidate.key !== 'dashboard')
  if (area === undefined) return <Navigate to="/app" replace />

  // an area with screens (Données de base, Paramètres) opens on its first screen
  const entries = visibleEntries(area, me.permissions)
  if (entries.length > 0) return <Navigate to={entries[0].path} replace />

  const back = <Button onClick={() => void navigate('/app')}>{t('common.backHome')}</Button>
  if (!canSeeArea(area, me.permissions)) {
    return <Result status="403" title={t('forbidden.title')} subTitle={t('forbidden.text')} extra={back} />
  }
  return <Result status="info" title={t(area.labelKey)} subTitle={t('comingSoon.text')} extra={back} />
}
