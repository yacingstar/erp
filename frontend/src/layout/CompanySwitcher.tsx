import { App, Select } from 'antd'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useSelectCompany } from '../auth/actions'
import { useSession } from '../auth/session'
import { errorMessage } from '../i18n/errorMessage'
import { companyName } from './companyName'

/** Header drop-down: switch to another company of the user. Goes back to the dashboard of the new company. */
export function CompanySwitcher() {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const navigate = useNavigate()
  const { me } = useSession()
  const selectCompany = useSelectCompany()

  return (
    <Select<number>
      aria-label={t('header.company')}
      style={{ minWidth: 220, maxWidth: '50vw' }}
      value={me.currentCompany?.id}
      loading={selectCompany.isPending}
      disabled={selectCompany.isPending || me.companies.length < 2}
      options={me.companies.map((company) => ({ value: company.id, label: companyName(company) }))}
      onChange={(companyId) =>
        selectCompany.mutate(companyId, {
          onSuccess: () => void navigate('/app'),
          onError: (error) => void message.error(errorMessage(t, error)),
        })
      }
    />
  )
}
