import { Alert, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { usePlanUsage } from './usersApi'

/**
 * "Utilisateurs : 4 / 5" (or "Dépôts : 2 / 3") above a list, from GET /api/settings/plan. When the limit is reached,
 * a warning explains what it means (PLAN_LIMIT_REACHED: nothing more can be added or reactivated).
 */
export function PlanUsageNote({ resource }: { resource: 'users' | 'depots' }) {
  const { t } = useTranslation()
  const plan = usePlanUsage()
  const usage = plan.data?.[resource]
  if (usage === undefined) return null // not loaded (or not answered): nothing to show
  const text =
    usage.max === null
      ? t(`plan.${resource}Unlimited`, { current: usage.current })
      : t(`plan.${resource}`, { current: usage.current, max: usage.max })
  const full = usage.max !== null && usage.current >= usage.max
  return full ? (
    <Alert type="warning" showIcon title={text} description={t(`plan.${resource}Full`, { max: usage.max })} />
  ) : (
    <Typography.Text type="secondary" data-testid={`plan-${resource}`}>
      {text}
    </Typography.Text>
  )
}
