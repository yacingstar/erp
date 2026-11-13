import { Button } from 'antd'
import { lazy, Suspense, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSession } from '../../auth/session'
import type { ImportType } from '../types'

// The wizard (steps, table, upload...) is only downloaded the first time someone clicks "Importer".
const ImportWizard = lazy(() => import('./ImportWizard'))

/**
 * The "Importer" button of the Produits / Clients / Fournisseurs lists: opens the 3-step import wizard.
 * Shown only to users with masterdata.edit (the import endpoints need it).
 */
export function ImportButton({ type }: { type: ImportType }) {
  const { t } = useTranslation()
  const { hasPermission } = useSession()
  const [open, setOpen] = useState(false)
  const [everOpened, setEverOpened] = useState(false)

  if (!hasPermission('masterdata.edit')) return null
  return (
    <>
      <Button
        onClick={() => {
          setEverOpened(true)
          setOpen(true)
        }}
      >
        {t('import.button')}
      </Button>
      {everOpened && (
        <Suspense fallback={null}>
          <ImportWizard type={type} open={open} onClose={() => setOpen(false)} />
        </Suspense>
      )}
    </>
  )
}
