import { Flex, Layout, Menu, Typography, theme } from 'antd'
import { useTranslation } from 'react-i18next'
import { Outlet, useLocation, useNavigate } from 'react-router'
import { useSession } from '../auth/session'
import { LanguageSwitch } from '../components/LanguageSwitch'
import { CompanySwitcher } from './CompanySwitcher'
import { UserMenu } from './UserMenu'
import { areaOfPath, entryOfPath, visibleEntries, visibleMenuAreas } from './menu'

/**
 * The frame of every page under /app: side menu (only the areas and screens the user has permissions for), header (company
 * switcher, language, user menu), and the page itself in <Outlet />.
 * RTL: antd's ConfigProvider direction + <html dir="rtl"> put the menu on the right in Arabic.
 * On small screens (< lg) the menu folds away behind antd's built-in button.
 */
export default function AppLayout() {
  const { t } = useTranslation()
  const { token } = theme.useToken()
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const { me } = useSession()

  const areas = visibleMenuAreas(me.permissions)
  const selectedArea = areaOfPath(pathname)
  const selectedEntry = entryOfPath(pathname)
  // an area with visible sub-entries is a folder of the menu; without any it is a plain link
  const items = areas.map((area) => {
    const entries = visibleEntries(area, me.permissions)
    return entries.length === 0
      ? { key: area.path, label: t(area.labelKey) }
      : {
          key: area.path,
          label: t(area.labelKey),
          children: entries.map((entry) => ({ key: entry.path, label: t(entry.labelKey) })),
        }
  })

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Layout.Sider breakpoint="lg" collapsedWidth={0} width={230}>
        <Typography.Title level={4} style={{ color: '#fff', margin: 0, padding: '16px 24px' }}>
          {t('app.name')}
        </Typography.Title>
        <Menu
          theme="dark"
          mode="inline"
          selectedKeys={selectedEntry ? [selectedEntry.path] : selectedArea ? [selectedArea.path] : []}
          defaultOpenKeys={selectedArea ? [selectedArea.path] : []}
          items={items}
          onClick={({ key }) => void navigate(key)}
        />
      </Layout.Sider>
      <Layout>
        <Layout.Header style={{ background: token.colorBgContainer, paddingInline: 16 }}>
          <Flex align="center" justify="space-between" gap={12} style={{ height: '100%' }}>
            <CompanySwitcher />
            <Flex align="center" gap={12}>
              <LanguageSwitch />
              <UserMenu />
            </Flex>
          </Flex>
        </Layout.Header>
        <Layout.Content style={{ padding: 24 }}>
          <Outlet />
        </Layout.Content>
      </Layout>
    </Layout>
  )
}
