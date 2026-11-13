import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { Form, Input } from 'antd'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import i18n, { changeLanguage } from '../i18n'
import { renderScreen, VIEWER } from '../test/render'
import { EntityDrawer } from './EntityDrawer'
import { required } from './rules'

interface Values {
  code: string
  name: string
}

async function renderDrawer(
  options: { save?: (values: Values) => Promise<{ id: number }>; permissions?: string[]; language?: 'fr' | 'ar' } = {},
) {
  const save = options.save ?? vi.fn(async () => ({ id: 1 }))
  const onClose = vi.fn()
  const onSaved = vi.fn()
  const t = i18n.t.bind(i18n)
  await renderScreen(
    <EntityDrawer<Values, { id: number }>
      open
      onClose={onClose}
      formKey="new"
      title="Nouveau test"
      initialValues={{}}
      readOnly={options.permissions !== undefined}
      save={save}
      onSaved={onSaved}
    >
      {() => (
        <>
          <Form.Item name="code" label="Code" rules={[required(t)]}>
            <Input />
          </Form.Item>
          <Form.Item name="name" label="Nom">
            <Input />
          </Form.Item>
        </>
      )}
    </EntityDrawer>,
    { permissions: options.permissions, language: options.language },
  )
  await screen.findByText('Nouveau test')
  return { save, onClose, onSaved }
}

const typeIn = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } })
const click = (name: string) => act(async () => void fireEvent.click(screen.getByRole('button', { name })))

afterEach(async () => {
  cleanup()
  await changeLanguage('fr')
})

describe('side form', () => {
  it('closes at once when nothing was modified', async () => {
    const { onClose } = await renderDrawer()
    await click('Annuler')
    expect(onClose).toHaveBeenCalled()
  })

  it('asks "unsaved changes" when closing a modified form; keep editing or discard', async () => {
    const { onClose } = await renderDrawer()
    typeIn('Code', 'P1')

    await click('Annuler')
    expect((await screen.findAllByText('Abandonner les modifications ?')).length).toBeGreaterThan(0)
    expect(onClose).not.toHaveBeenCalled()

    // "Continuer la saisie" keeps the form
    fireEvent.click(screen.getByRole('button', { name: 'Continuer la saisie' }))
    expect(onClose).not.toHaveBeenCalled()
    expect((screen.getByLabelText('Code') as HTMLInputElement).value).toBe('P1')

    // "Abandonner" closes it
    await click('Annuler')
    await screen.findAllByText('Abandonner les modifications ?')
    fireEvent.click(screen.getAllByRole('button', { name: 'Abandonner' }).at(-1) as HTMLElement)
    await waitFor(() => expect(onClose).toHaveBeenCalled())
  })

  it('checks the fields before sending (required code)', async () => {
    const { save } = await renderDrawer()
    await click('Enregistrer')
    expect(await screen.findByText('Ce champ est obligatoire.')).toBeTruthy()
    expect(save).not.toHaveBeenCalled()
  })

  it('sends the values and reports the saved row', async () => {
    const { save, onSaved } = await renderDrawer()
    typeIn('Code', 'P1')
    typeIn('Nom', 'Riz')
    await click('Enregistrer')
    await waitFor(() => expect(onSaved).toHaveBeenCalledWith({ id: 1 }))
    expect(save).toHaveBeenCalledWith({ code: 'P1', name: 'Riz' })
  })

  it('DUPLICATE_CODE from the server appears under the Code field', async () => {
    const save = vi.fn(async () => {
      throw new ApiError(409, 'DUPLICATE_CODE', 'x', { field: 'code', value: 'P1' })
    })
    const { onSaved } = await renderDrawer({ save })
    typeIn('Code', 'P1')
    await click('Enregistrer')

    const message = await screen.findByText('Ce code existe déjà.')
    expect(message.closest('.ant-form-item')?.querySelector('input#code')).not.toBeNull() // under the code field
    expect(onSaved).not.toHaveBeenCalled()
    expect(document.querySelector('.ant-alert')).toBeNull() // not duplicated as an alert
  })

  it('VALIDATION_ERROR from the server marks each field it names', async () => {
    const save = vi.fn(async () => {
      throw new ApiError(400, 'VALIDATION_ERROR', 'x', { fields: { name: 'too long' } })
    })
    await renderDrawer({ save })
    typeIn('Code', 'P1')
    await click('Enregistrer')

    const message = await screen.findByText('Valeur invalide.')
    expect(message.closest('.ant-form-item')?.querySelector('input#name')).not.toBeNull()
  })

  it('any other error is an alert above the form, translated', async () => {
    const save = vi.fn(async () => {
      throw new ApiError(409, 'LAST_ACTIVE_DEPOT', 'x')
    })
    await renderDrawer({ save })
    typeIn('Code', 'P1')
    await click('Enregistrer')

    const alert = await waitFor(() => {
      const found = document.querySelector<HTMLElement>('.ant-alert')
      expect(found).not.toBeNull()
      return found as HTMLElement
    })
    expect(within(alert).getByText("Impossible d'archiver le dernier dépôt actif.")).toBeTruthy()
  })

  it('read-only (no edit permission): no Save button, the button says Fermer', async () => {
    await renderDrawer({ permissions: VIEWER })
    expect(screen.queryByRole('button', { name: 'Enregistrer' })).toBeNull()
    const footer = document.querySelector('.ant-drawer-footer') as HTMLElement // (the ✕ of the header is also "Fermer")
    expect(within(footer).getByRole('button', { name: 'Fermer' })).toBeTruthy()
  })

  it('RTL: in Arabic the drawer opens on the left (the end side) with Arabic buttons', async () => {
    await renderDrawer({ language: 'ar' })
    expect(document.documentElement.dir).toBe('rtl')
    expect(document.querySelector('.ant-drawer-left')).not.toBeNull()
    expect(document.querySelector('.ant-drawer-right')).toBeNull()
    expect(screen.getByRole('button', { name: 'حفظ' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'إلغاء' })).toBeTruthy()
  })
})
