import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import i18n, { changeLanguage } from '../../i18n'
import { fakeBackend, renderScreen } from '../../test/render'
import type { ImportReport } from '../types'
import ImportWizard from './ImportWizard'
import { rowErrorText } from './rowErrorText'

const report = (overrides: Partial<ImportReport>): ImportReport => ({
  type: 'products',
  mode: 'preview',
  onExisting: 'error',
  totalRows: 3,
  toCreate: 3,
  toUpdate: 0,
  rowsWithErrors: 0,
  errorCount: 0,
  errors: [],
  errorsTruncated: false,
  newFamilies: [],
  committed: false,
  ...overrides,
})

const withErrors = report({
  toCreate: 1,
  rowsWithErrors: 2,
  errorCount: 3,
  errors: [
    { row: 3, column: 'Code *', code: 'REQUIRED', params: {} },
    { row: 4, column: 'TVA *', code: 'UNKNOWN_REFERENCE', params: { value: 'TVA7' } },
    { row: 4, column: 'Désignation FR *', code: 'TOO_LONG', params: { max: 200 } },
  ],
})

afterEach(async () => {
  cleanup()
  vi.unstubAllGlobals()
  await changeLanguage('fr')
})

async function openWizard() {
  const onClose = vi.fn()
  const view = await renderScreen(<ImportWizard type="products" open onClose={onClose} />)
  await screen.findByText('Importer des produits')
  return { ...view, onClose }
}

function chooseFile(name = 'produits.xlsx') {
  const file = new File(['x'], name, { type: 'application/octet-stream' })
  fireEvent.change(screen.getByLabelText('Fichier à importer (.xlsx ou .csv)'), { target: { files: [file] } })
  return file
}

const button = (name: string | RegExp) => screen.getByRole('button', { name }) as HTMLButtonElement

describe('import wizard', () => {
  it('step 1: warns to delete the example row, offers the template, and needs a file', async () => {
    await openWizard()
    expect(screen.getByText(/supprimez la ligne d'exemple avant d'importer/)).toBeTruthy()
    const template = screen.getByRole('link', { name: /Télécharger le modèle/ })
    expect(template.getAttribute('href')).toBe('/api/masterdata/import/templates/products.xlsx')

    expect(button('Vérifier le fichier').disabled).toBe(true)
    chooseFile()
    expect(button('Vérifier le fichier').disabled).toBe(false)
  })

  it('refuses a file that is not .xlsx / .csv before sending it', async () => {
    const calls = fakeBackend(() => [200, report({})])
    await openWizard()
    chooseFile('notes.docx')
    expect(await screen.findByText(/Format non pris en charge/)).toBeTruthy()
    expect(button('Vérifier le fichier').disabled).toBe(true)
    expect(calls).toHaveLength(0)
  })

  it('preview with errors: counts, translated error rows, and the import button stays disabled', async () => {
    const calls = fakeBackend(() => [200, withErrors])
    await openWizard()
    chooseFile()
    fireEvent.click(button('Vérifier le fichier'))

    // the preview request: file + mode=preview + onExisting=error
    await screen.findByText('3 erreur(s) dans 2 ligne(s).', { exact: false })
    expect(calls[0].method).toBe('POST')
    expect(calls[0].url).toBe('/api/masterdata/import/products?mode=preview&onExisting=error')
    expect(calls[0].body).toBeInstanceOf(FormData)

    // counts
    expect(screen.getByText('À créer')).toBeTruthy()
    expect(screen.getByText('Lignes en erreur')).toBeTruthy()
    // the table: row, column and the message translated from the code + params
    expect(screen.getByText('Valeur obligatoire.')).toBeTruthy()
    expect(screen.getByText('« TVA7 » est introuvable.')).toBeTruthy()
    expect(screen.getByText('Texte trop long (200 caractères au maximum).')).toBeTruthy()
    expect(screen.getByText('Code *')).toBeTruthy()

    expect(button(/^Importer \(/).disabled).toBe(true) // nothing can be imported while there is an error
    fireEvent.click(button(/^Importer \(/))
    expect(calls).toHaveLength(1) // no commit request
  })

  it('shows a notice when only the first errors are listed', async () => {
    fakeBackend(() => [200, { ...withErrors, errorCount: 2500, errorsTruncated: true }])
    await openWizard()
    chooseFile()
    fireEvent.click(button('Vérifier le fichier'))
    expect(await screen.findByText('Seules les 3 premières erreurs sur 2500 sont affichées.')).toBeTruthy()
  })

  it('preview without errors -> import -> success summary, and the lists are refreshed', async () => {
    const calls = fakeBackend((_method, url) =>
      url.includes('mode=commit')
        ? [200, report({ mode: 'commit', committed: true, toCreate: 3, newFamilies: ['Épicerie'] })]
        : [200, report({ newFamilies: ['Épicerie'] })],
    )
    const { queryClient } = await openWizard()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')

    chooseFile()
    fireEvent.click(button('Vérifier le fichier'))
    await screen.findByText('Aucune erreur : le fichier est prêt à être importé.')
    expect(screen.getByText('Épicerie')).toBeTruthy() // the new family that will be created

    const commit = button('Importer (3)')
    expect(commit.disabled).toBe(false)
    fireEvent.click(commit)

    expect(await screen.findByText('Importation terminée')).toBeTruthy()
    expect(screen.getByText('3 créé(s), 0 mis à jour.')).toBeTruthy()
    expect(calls.map((call) => call.url)).toEqual([
      '/api/masterdata/import/products?mode=preview&onExisting=error',
      '/api/masterdata/import/products?mode=commit&onExisting=error',
    ])
    // the product list (and the families, which an import may create) are refreshed
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['masterdata', 'products'] })
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['masterdata', 'families'] })
  })

  it('"if the code exists: update" is sent to the server', async () => {
    const calls = fakeBackend(() => [200, report({ toCreate: 1, toUpdate: 2 })])
    await openWizard()
    chooseFile()
    fireEvent.click(screen.getByLabelText('Mettre à jour la fiche existante'))
    fireEvent.click(button('Vérifier le fichier'))
    await screen.findByText('Aucune erreur : le fichier est prêt à être importé.')
    expect(calls[0].url).toBe('/api/masterdata/import/products?mode=preview&onExisting=update')
    expect(button('Importer (3)')).toBeTruthy() // 1 to create + 2 to update
  })

  it('a file error from the server is shown on step 1 (MISSING_COLUMN with its columns)', async () => {
    fakeBackend(() => [400, { code: 'MISSING_COLUMN', message: 'x', details: { columns: ['TVA', 'Unité'] } }])
    await openWizard()
    chooseFile()
    fireEvent.click(button('Vérifier le fichier'))
    expect(await screen.findByText('Colonne(s) obligatoire(s) absente(s) du fichier : TVA,Unité.')).toBeTruthy()
    expect(button('Vérifier le fichier')).toBeTruthy() // still on step 1
  })

  it('a commit refused because the data changed shows the fresh errors and stays on step 2', async () => {
    fakeBackend((_method, url) =>
      url.includes('mode=commit')
        ? [400, { code: 'IMPORT_HAS_ERRORS', message: 'x', details: { report: withErrors } }]
        : [200, report({})],
    )
    await openWizard()
    chooseFile()
    fireEvent.click(button('Vérifier le fichier'))
    await screen.findByText('Aucune erreur : le fichier est prêt à être importé.')
    fireEvent.click(button('Importer (3)'))

    expect(await screen.findByText('Le fichier contient des erreurs : rien n\'a été importé.')).toBeTruthy()
    await waitFor(() => expect(screen.getByText('Valeur obligatoire.')).toBeTruthy())
    expect(button(/^Importer \(/).disabled).toBe(true)
  })
})

describe('row error messages', () => {
  const t = i18n.t.bind(i18n)

  it('every code has a French and an Arabic text, with its parameters', async () => {
    const codes = [
      'REQUIRED', 'TOO_LONG', 'INVALID_NUMBER', 'OUT_OF_RANGE', 'TOO_MANY_DECIMALS', 'INVALID_VALUE', 'INVALID_EMAIL',
      'UNKNOWN_REFERENCE', 'ARCHIVED_REFERENCE', 'DUPLICATE_CODE', 'DUPLICATE_BARCODE', 'DUPLICATE_IN_FILE',
      'PACKAGING_INCOMPLETE', 'PERMISSION_REQUIRED',
    ]
    for (const language of ['fr', 'ar'] as const) {
      await changeLanguage(language)
      for (const code of codes) {
        const text = rowErrorText(t, { row: 2, column: 'X', code, params: { value: 'v', max: 5, firstRow: 2 } })
        expect(text, `${language} ${code}`).not.toContain('import.rowErrors')
        expect(text, `${language} ${code}`).not.toMatch(/^Erreur «/)
      }
    }
  })

  it('lists (allowed values) are joined, an unknown code says its code', () => {
    expect(rowErrorText(t, { row: 2, column: 'X', code: 'INVALID_VALUE', params: { value: 'peut-être', allowed: ['oui', 'non'] } })).toBe(
      'Valeur « peut-être » non autorisée (attendu : oui / non).',
    )
    expect(rowErrorText(t, { row: 2, column: 'X', code: 'SOMETHING_NEW', params: {} })).toBe('Erreur « SOMETHING_NEW ».')
  })
})
