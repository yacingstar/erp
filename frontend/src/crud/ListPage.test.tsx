import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import i18n, { changeLanguage } from '../i18n'
import { EDITOR, renderScreen, VIEWER } from '../test/render'
import { activeColumn } from './activeColumn'
import { ListPage, type ListRow } from './ListPage'
import type { Page } from './listQuery'

interface Row extends ListRow {
  code: string
  name: string
}

const rows: Row[] = [
  { id: 1, code: 'P1', name: 'Riz', active: true },
  { id: 2, code: 'P2', name: 'Sucre', active: false },
]

function page(items: Row[], totalItems = items.length): Page<Row> {
  return { items, page: 0, size: 50, totalItems, totalPages: Math.ceil(totalItems / 50) }
}

/** The list screen with a fake `fetchList`: the tests look at the query strings it receives. */
async function renderList(
  options: { permissions?: string[]; totalItems?: number; language?: 'fr' | 'ar' } = {},
  extra: Partial<Parameters<typeof ListPage<Row>>[0]> = {},
) {
  const fetchList = vi.fn(async (_query: string) => page(rows, options.totalItems ?? rows.length))
  const onOpen = vi.fn()
  const onNew = vi.fn()
  const archive = vi.fn(async (_id: number) => {})
  const unarchive = vi.fn(async (_id: number) => {})
  const view = await renderScreen(
    <ListPage<Row>
      title="Produits"
      queryKey={['test', 'rows']}
      fetchList={fetchList}
      editPermission="masterdata.edit"
      newLabel="Nouveau produit"
      onNew={onNew}
      onOpen={onOpen}
      archive={{ archive, unarchive }}
      rowLabel={(row) => row.name}
      columns={[
        { key: 'code', title: 'Code', dataIndex: 'code', sorter: true },
        { key: 'name', title: 'Nom', dataIndex: 'name', sorter: true },
        activeColumn(i18n.t.bind(i18n)),
      ]}
      {...extra}
    />,
    { permissions: options.permissions, language: options.language },
  )
  return { ...view, fetchList, onOpen, onNew, archive, unarchive }
}

const lastQuery = (fetchList: ReturnType<typeof vi.fn>) => new URLSearchParams(fetchList.mock.calls.at(-1)?.[0] as string)

afterEach(async () => {
  cleanup()
  await changeLanguage('fr')
})

describe('list page', () => {
  it('first request: active rows, first page of 50, no search, no sort', async () => {
    const { fetchList } = await renderList()
    await screen.findByText('Riz')
    expect(fetchList.mock.calls[0][0]).toBe('status=active&page=0&size=50')
  })

  it('search: debounced, sent as q, goes back to page 1', async () => {
    const { fetchList } = await renderList({ totalItems: 120 })
    await screen.findByText('Riz')
    const callsBefore = fetchList.mock.calls.length

    const box = screen.getByLabelText('Rechercher')
    fireEvent.change(box, { target: { value: 'r' } })
    fireEvent.change(box, { target: { value: 'ri' } })
    fireEvent.change(box, { target: { value: 'riz' } })
    expect(fetchList.mock.calls.length).toBe(callsBefore) // nothing sent while typing

    await waitFor(() => expect(lastQuery(fetchList).get('q')).toBe('riz'))
    expect(fetchList.mock.calls.length).toBe(callsBefore + 1) // ONE request for the three keys
    expect(lastQuery(fetchList).get('page')).toBe('0')
  })

  it('status filter: Archivés and Tous', async () => {
    const { fetchList } = await renderList()
    await screen.findByText('Riz')

    fireEvent.click(screen.getByText('Archivés'))
    await waitFor(() => expect(lastQuery(fetchList).get('status')).toBe('archived'))

    fireEvent.click(screen.getByText('Tous'))
    await waitFor(() => expect(lastQuery(fetchList).get('status')).toBe('all'))
  })

  it('paging: page 2 asks for page=1; a new filter goes back to page 1', async () => {
    const { fetchList } = await renderList({ totalItems: 120 })
    await screen.findByText('Riz')

    fireEvent.click(screen.getByTitle('2').querySelector('a') as HTMLElement) // page 2 of the pager
    await waitFor(() => expect(lastQuery(fetchList).get('page')).toBe('1'))

    fireEvent.click(screen.getByText('Archivés'))
    await waitFor(() => expect(lastQuery(fetchList).get('status')).toBe('archived'))
    expect(lastQuery(fetchList).get('page')).toBe('0')
  })

  it('sorting: click the header = sort=code, again = sort=code,desc, again = no sort', async () => {
    const { fetchList } = await renderList()
    await screen.findByText('Riz')

    fireEvent.click(screen.getByRole('columnheader', { name: /Code/ }))
    await waitFor(() => expect(lastQuery(fetchList).get('sort')).toBe('code'))

    fireEvent.click(screen.getByRole('columnheader', { name: /Code/ }))
    await waitFor(() => expect(lastQuery(fetchList).get('sort')).toBe('code,desc'))

    fireEvent.click(screen.getByRole('columnheader', { name: /Code/ }))
    await waitFor(() => expect(lastQuery(fetchList).has('sort')).toBe(false))
  })

  it('extra filters of the screen are sent and reset the page', async () => {
    const { fetchList } = await renderList({ totalItems: 120 }, { filters: { familyId: 3, wilaya: undefined } })
    await screen.findByText('Riz')
    expect(lastQuery(fetchList).get('familyId')).toBe('3')
    expect(lastQuery(fetchList).has('wilaya')).toBe(false)
  })

  it('"Nouveau" and the archive action need the edit permission', async () => {
    const withEdit = await renderList({ permissions: EDITOR })
    await screen.findByText('Riz')
    expect(screen.getByRole('button', { name: 'Nouveau produit' })).toBeTruthy()
    expect(screen.getAllByRole('button', { name: /Archiver|Désarchiver/ })).toHaveLength(2)
    withEdit.unmount()

    await renderList({ permissions: VIEWER })
    await screen.findByText('Riz')
    expect(screen.queryByRole('button', { name: 'Nouveau produit' })).toBeNull()
    expect(screen.queryByRole('button', { name: /Archiver|Désarchiver/ })).toBeNull()
  })

  it('clicking a row opens it; the "Nouveau" button calls onNew', async () => {
    const { onOpen, onNew } = await renderList()
    fireEvent.click(await screen.findByText('Sucre'))
    expect(onOpen).toHaveBeenCalledWith(expect.objectContaining({ id: 2, code: 'P2' }))

    fireEvent.click(screen.getByRole('button', { name: 'Nouveau produit' }))
    expect(onNew).toHaveBeenCalled()
  })

  it('archive asks for a confirmation, then archives that row (and does not open it)', async () => {
    const { archive, onOpen } = await renderList()
    await screen.findByText('Riz')

    fireEvent.click(screen.getByRole('button', { name: 'Archiver' }))
    const dialog = await waitFor(() => {
      const found = document.querySelector<HTMLElement>('.ant-modal-confirm')
      expect(found).not.toBeNull()
      return found as HTMLElement
    })
    expect(dialog.querySelector('.ant-modal-confirm-title')?.textContent).toBe('Archiver « Riz » ?')
    expect(archive).not.toHaveBeenCalled()

    fireEvent.click(within(dialog).getByRole('button', { name: 'Archiver' }))
    await waitFor(() => expect(archive).toHaveBeenCalledWith(1))
    expect(onOpen).not.toHaveBeenCalled()
  })

  it('an archived row offers Désarchiver', async () => {
    const { unarchive } = await renderList()
    await screen.findByText('Sucre')
    fireEvent.click(screen.getByRole('button', { name: 'Désarchiver' }))
    const dialog = await waitFor(() => {
      const found = document.querySelector<HTMLElement>('.ant-modal-confirm')
      expect(found).not.toBeNull()
      return found as HTMLElement
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Désarchiver' }))
    await waitFor(() => expect(unarchive).toHaveBeenCalledWith(2))
  })

  it('a refused archive shows the translated reason', async () => {
    const { ApiError } = await import('../api/client')
    const archive = vi.fn(async () => {
      throw new ApiError(409, 'LAST_ACTIVE_DEPOT', 'x')
    })
    await renderList({}, { archive: { archive, unarchive: vi.fn() } })
    await screen.findByText('Riz')
    fireEvent.click(screen.getByRole('button', { name: 'Archiver' }))
    const dialog = await waitFor(() => document.querySelector('.ant-modal-confirm') as HTMLElement)
    fireEvent.click(within(dialog).getByRole('button', { name: 'Archiver' }))
    expect(await screen.findByText('Impossible d\'archiver le dernier dépôt actif.')).toBeTruthy()
  })

  it('RTL: in Arabic the texts and the table are right-to-left', async () => {
    await renderList({ language: 'ar' })
    await screen.findByText('Riz')
    expect(document.documentElement.dir).toBe('rtl')
    expect(screen.getByText('الكل')).toBeTruthy() // status filter "Tous"
    expect(document.querySelector('[class*="-rtl"]')).not.toBeNull() // antd components are in rtl mode
    expect(document.querySelector('.ant-table-wrapper-rtl, .ant-table-rtl')).not.toBeNull()
  })
})
