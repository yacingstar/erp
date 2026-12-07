import { Alert, Checkbox, Flex, Skeleton, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useSession } from '../auth/session'
import { currentLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { usePermissionCatalogue } from './usersApi'

/**
 * The permissions of a role as grouped checkboxes (antd form control: `value` / `onChange`), each with its
 * description in the current language (permissionNames.* in the json files; the backend catalogue's French / Arabic
 * text if a new code is not translated yet) and its code.
 * A manager who is not the owner can't give a permission they don't have (PERMISSION_ESCALATION on the server): those
 * boxes are disabled while unticked (an already ticked one can still be removed).
 */
export function PermissionChecklist({
  value,
  onChange,
  disabled,
}: {
  value?: string[]
  onChange?: (value: string[]) => void
  disabled?: boolean
}) {
  const { t } = useTranslation()
  const { me } = useSession()
  const catalogue = usePermissionCatalogue()
  const selected = new Set(value ?? [])
  const arabic = currentLanguage() === 'ar'
  const grantable = (code: string) => me.user.owner || me.permissions.includes(code)

  if (catalogue.error) return <Alert type="error" showIcon title={errorMessage(t, catalogue.error)} />
  if (catalogue.data === undefined) return <Skeleton active />

  function set(codes: string[], on: boolean) {
    const next = new Set(selected)
    codes.forEach((code) => (on ? next.add(code) : next.delete(code)))
    onChange?.([...next].sort())
  }

  return (
    <Flex vertical gap={16}>
      {catalogue.data.map((group) => {
        const codes = group.permissions.map((p) => p.code)
        const ticked = codes.filter((c) => selected.has(c)).length
        const changeable = codes.filter((c) => selected.has(c) || grantable(c))
        return (
          <Flex key={group.group} vertical gap={4} role="group" aria-label={t(`permissionGroups.${group.group}`)}>
            <Checkbox
              checked={ticked === codes.length}
              indeterminate={ticked > 0 && ticked < codes.length}
              disabled={disabled || changeable.length === 0}
              onChange={(e) => set(changeable, e.target.checked)}
            >
              <Typography.Text strong>
                {t(`permissionGroups.${group.group}`)} ({ticked}/{codes.length})
              </Typography.Text>
            </Checkbox>
            <Flex vertical gap={2} style={{ paddingInlineStart: 24 }}>
              {group.permissions.map((p) => (
                <Checkbox
                  key={p.code}
                  checked={selected.has(p.code)}
                  disabled={disabled || (!selected.has(p.code) && !grantable(p.code))}
                  onChange={(e) => set([p.code], e.target.checked)}
                >
                  {t(`permissionNames.${p.code}`, { defaultValue: arabic ? p.descriptionAr : p.descriptionFr })}{' '}
                  <Typography.Text type="secondary" style={{ fontSize: 12 }} dir="ltr">
                    {p.code}
                  </Typography.Text>
                </Checkbox>
              ))}
            </Flex>
          </Flex>
        )
      })}
    </Flex>
  )
}
