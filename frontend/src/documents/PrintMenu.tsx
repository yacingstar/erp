import { Button, Dropdown, Space, type MenuProps } from 'antd'
import { useTranslation } from 'react-i18next'
import { openInNewTab, pdfUrl, PRINT_LANGUAGES as LANGUAGES, type PrintLanguage } from './print'

export interface PrintMenuProps {
  /** the document's API path without /api: "/sales/documents/12", "/purchases/documents/5" */
  documentPath: string
  /** the company's default (company.document_language): the main button prints in it */
  defaultLanguage: PrintLanguage
  /** delivery notes and purchase orders: also "sans prix" (for the driver / the supplier) */
  pricesChoice?: boolean
  disabled?: boolean
}

/**
 * "Imprimer": the main button opens the PDF in the company's default language; the arrow lists Français /
 * العربية / Bilingue (and, for a delivery note or an order, the same without prices). The PDF opens in a new tab.
 */
export function PrintMenu({ documentPath, defaultLanguage, pricesChoice = false, disabled }: PrintMenuProps) {
  const { t } = useTranslation()
  const items: MenuProps['items'] = [
    ...LANGUAGES.map((language) => ({ key: `${language}:true`, label: t(`print.languages.${language}`) })),
    ...(pricesChoice
      ? [
          { type: 'divider' as const },
          ...LANGUAGES.map((language) => ({
            key: `${language}:false`,
            label: t('print.withoutPrices', { language: t(`print.languages.${language}`) }),
          })),
        ]
      : []),
  ]
  return (
    <Space.Compact>
      <Button disabled={disabled} onClick={() => openInNewTab(pdfUrl(documentPath, defaultLanguage))}>
        {t('print.print', { language: t(`print.languages.${defaultLanguage}`) })}
      </Button>
      <Dropdown
        disabled={disabled}
        trigger={['click']}
        menu={{
          items,
          onClick: ({ key }) => {
            const [language, prices] = key.split(':')
            openInNewTab(pdfUrl(documentPath, language as PrintLanguage, prices === 'true'))
          },
        }}
      >
        <Button disabled={disabled} aria-label={t('print.more')}>
          ▾
        </Button>
      </Dropdown>
    </Space.Compact>
  )
}
