import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import type { Crud } from './createCrud'

type Selection = { mode: 'create' } | { mode: 'edit'; id: number }

/**
 * What the side form is showing: nothing (closed), a new row, or the row `id`. Gives the props <EntityDrawer>
 * needs (`open`, `formKey`, `loading`, `loadError`) and the loaded detail of the row being edited.
 * On close the selection is kept until the next opening, so the form does not go blank while it slides out.
 */
export function useDrawerSelection<ListItem, Detail, Request>(crud: Crud<ListItem, Detail, Request>) {
  const queryClient = useQueryClient()
  const [selection, setSelection] = useState<Selection>({ mode: 'create' })
  const [open, setOpen] = useState(false)

  const editId = selection.mode === 'edit' ? selection.id : null
  const detail = crud.useDetail(editId, open)

  return {
    open,
    isEdit: selection.mode === 'edit',
    /** 'new' or `edit-<id>`: the key of the form (a new form instance when it changes) */
    formKey: selection.mode === 'edit' ? `edit-${selection.id}` : 'new',
    /** the row being edited (undefined while loading and for a new row) */
    detail: detail.data,
    /** an existing row whose detail is still being loaded */
    loading: editId !== null && detail.isPending,
    loadError: detail.error,
    openNew: () => {
      setSelection({ mode: 'create' })
      setOpen(true)
    },
    openEdit: (id: number) => {
      // never start the form from an older copy of the row: load it again
      queryClient.removeQueries({ queryKey: [...crud.key, 'detail', id] })
      setSelection({ mode: 'edit', id })
      setOpen(true)
    },
    close: () => setOpen(false),
  }
}
