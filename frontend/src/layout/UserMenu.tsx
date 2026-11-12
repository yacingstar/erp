import { Button, Dropdown } from 'antd'
import { useTranslation } from 'react-i18next'
import { useNavigate } from 'react-router'
import { useLogout } from '../auth/actions'
import { useSession } from '../auth/session'

/** Header menu with the user's name: change password, logout. */
export function UserMenu() {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const { me } = useSession()
  const logout = useLogout()

  return (
    <Dropdown
      trigger={['click']}
      menu={{
        items: [
          { key: 'change-password', label: t('header.changePassword') },
          { type: 'divider' },
          { key: 'logout', label: t('header.logout'), danger: true },
        ],
        onClick: ({ key }) => {
          if (key === 'change-password') void navigate('/app/change-password')
          if (key === 'logout') logout.mutate(undefined, { onSettled: () => void navigate('/login', { replace: true }) })
        },
      }}
    >
      <Button type="text" loading={logout.isPending}>
        {me.user.fullName}
      </Button>
    </Dropdown>
  )
}
