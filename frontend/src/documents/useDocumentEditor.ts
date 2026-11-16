/**
 * THE state of a document editor page (purchases now, sales next), written once:
 *
 *  - loads the document (or starts a new one), keeps the header (an antd Form) and the lines (React state);
 *  - `dirty`: what is on screen differs from the last saved version. Computed by comparing the REQUEST that would
 *    be sent now with the request of the loaded version, so "typed 5, then 5 again" is not dirty;
 *  - save (POST for a new document, then `onCreated` to go to its URL; PUT = the whole draft), validate, cancel,
 *    delete; after each answer the screen shows the SERVER's version (lines, totals, number);
 *  - server errors placed under the header field or on the line row (documentErrors.ts), the rest in an alert.
 *
 * A module gives the calls and three converters (detail → header + lines, new document, header + lines →
 * request): see PurchaseEditorPage.tsx (and TransferEditorPage / CountEditorPage) for complete examples.
 */
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { App, Form, type FormInstance } from 'antd'
import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { askReload, isStaleVersion, withVersion } from '../api/staleVersion'
import { mapDocumentError, NO_ERRORS, type DocumentErrors } from './documentErrors'
import type { EditorLine } from './types'
import { useLeaveGuard } from './useLeaveGuard'

/** Confirmations sent with a validation (sales: { acceptBelowCost: true }...). */
export type ValidateFlags = Record<string, boolean>

export interface EditorState<Header> {
  header: Header
  lines: EditorLine[]
}

export interface DocumentEditorConfig<Detail, Header, Request> {
  /** null = a new document */
  id: number | null
  /** cache key root of the detail, e.g. ['purchases', 'documents', 'detail']; the id is added */
  queryKey: readonly unknown[]
  /** cache keys refreshed after every change (the lists) */
  invalidateKeys: readonly (readonly unknown[])[]
  load: (id: number, signal?: AbortSignal) => Promise<Detail>
  create: (body: Request) => Promise<Detail>
  update: (id: number, body: Request) => Promise<Detail>
  remove: (id: number) => Promise<unknown>
  /** `flags`: the confirmations the user gave (sales: acceptBelowCost, acceptCreditLimitOverride) */
  validate: (id: number, flags?: ValidateFlags) => Promise<Detail>
  cancel?: (id: number, reason: string) => Promise<Detail>
  idOf: (detail: Detail) => number
  /** server version → what the screen edits */
  fromDetail: (detail: Detail) => EditorState<Header>
  /** a new document (defaults: today, the user's depot...) */
  initial: () => EditorState<Header>
  /** what is sent (PUT = the whole draft) */
  toRequest: (header: Header, lines: readonly EditorLine[]) => Request
  /** names of the header Form.Items: a server error on another field goes to the alert */
  headerFields: readonly string[]
  /** after the first save of a new document: go to its URL */
  onCreated: (detail: Detail) => void
  onDeleted: () => void
}

export interface DocumentEditor<Detail, Header> {
  detail: Detail | undefined
  isNew: boolean
  loading: boolean
  loadError: unknown
  form: FormInstance<Header>
  /** spread on the header <Form>: keeps `header` in sync with what is typed */
  formProps: { form: FormInstance<Header>; onValuesChange: (changed: Partial<Header>, all: Header) => void }
  header: Header
  /** set header values from code (they are also put in the form) */
  setHeader: (patch: Partial<Header>) => void
  lines: EditorLine[]
  setLines: (update: (lines: EditorLine[]) => EditorLine[]) => void
  updateLine: (index: number, patch: Partial<EditorLine>) => void
  removeLine: (index: number) => void
  dirty: boolean
  busy: boolean
  errors: DocumentErrors
  /** show a server error of another call (landed costs...) the same way */
  showError: (error: unknown) => void
  /** the server answered a new version (landed cost added...): show it */
  showDetail: (detail: Detail) => void
  save: () => Promise<Detail | null>
  /**
   * Validates the saved draft. `intercept`: called with a server error first; true = the caller handles it (a
   * confirmation dialog), so it is not shown in the editor.
   */
  validate: (flags?: ValidateFlags, intercept?: (error: unknown) => boolean) => Promise<Detail | null>
  cancel: (reason: string) => Promise<boolean>
  remove: () => Promise<boolean>
}

export function useDocumentEditor<Detail, Header extends object, Request>(
  config: DocumentEditorConfig<Detail, Header, Request>,
): DocumentEditor<Detail, Header> {
  const { t } = useTranslation()
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()
  const [form] = Form.useForm<Header>()

  const query = useQuery({
    queryKey: [...config.queryKey, config.id],
    queryFn: ({ signal }) => config.load(config.id as number, signal),
    enabled: config.id !== null,
    gcTime: 0, // always the database's version when the page opens
  })

  // ---- the version on screen: applied once per loaded / saved version (compared while rendering, like ListPage) ----
  const source: Detail | 'new' | undefined = config.id === null ? 'new' : query.data
  const [applied, setApplied] = useState<{ source: Detail | 'new' | undefined; state: EditorState<Header> | null }>({
    source: undefined,
    state: null,
  })
  const [header, setHeaderState] = useState<Header>({} as Header)
  const [lines, setLinesState] = useState<EditorLine[]>([])
  const [errors, setErrors] = useState<DocumentErrors>(NO_ERRORS)
  const [busy, setBusy] = useState(false)
  const [formVersion, setFormVersion] = useState(0)

  // the last detail answered by a save / validation (the loaded one is query.data): its version goes with the PUT (V22)
  const latest = useRef<Detail | undefined>(undefined)

  if (source !== undefined && source !== applied.source) {
    const state = source === 'new' ? config.initial() : config.fromDetail(source)
    setApplied({ source, state })
    setHeaderState(state.header)
    setLinesState(state.lines)
    setErrors(NO_ERRORS)
    setFormVersion((v) => v + 1)
  }

  // the antd form gets the applied header (outside rendering: it is another store)
  useEffect(() => {
    if (applied.state === null) return
    form.resetFields()
    form.setFieldsValue(applied.state.header as Parameters<FormInstance<Header>['setFieldsValue']>[0])
  }, [formVersion, applied.state, form])

  const baseline = applied.state === null ? null : JSON.stringify(config.toRequest(applied.state.header, applied.state.lines))
  const dirty = baseline !== null && JSON.stringify(config.toRequest(header, lines)) !== baseline
  const guard = useLeaveGuard(dirty)

  // the id to work on (a new document has one once its first save succeeded)
  const idRef = useRef<number | null>(config.id)
  useEffect(() => {
    idRef.current = config.id
  }, [config.id])

  const lineRefs = () => lines.map((l) => ({ productId: l.productId, sourceLineId: l.sourceLineId, lotId: l.lotId, lotNumber: l.lotNumber }))

  function showError(error: unknown) {
    const mapped = mapDocumentError(t, error, lineRefs())
    const known = Object.entries(mapped.fields).filter(([name]) => config.headerFields.includes(name))
    const unknown = Object.entries(mapped.fields).filter(([name]) => !config.headerFields.includes(name))
    form.setFields(known.map(([name, text]) => ({ name, errors: [text] })) as Parameters<FormInstance<Header>['setFields']>[0])
    const alert = [mapped.alert, ...unknown.map(([, text]) => text)].filter((x) => x !== null).join(' ')
    setErrors({ fields: mapped.fields, lines: mapped.lines, alert: alert === '' ? null : alert })
  }

  /** Refresh the lists, but not the detail just received (its key may start like a list key). */
  function refreshLists() {
    const isDetail = (key: readonly unknown[]) => config.queryKey.every((part, i) => key[i] === part)
    for (const key of config.invalidateKeys) {
      void queryClient.invalidateQueries({ queryKey: key, predicate: (query) => !isDetail(query.queryKey) })
    }
  }

  function showDetail(detail: Detail) {
    latest.current = detail
    queryClient.setQueryData([...config.queryKey, config.idOf(detail)], detail)
    refreshLists()
  }

  async function run<T>(work: () => Promise<T>, intercept?: (error: unknown) => boolean): Promise<T | null> {
    setBusy(true)
    setErrors(NO_ERRORS)
    try {
      return await work()
    } catch (error) {
      if (isStaleVersion(error)) {
        // someone else saved / validated it meanwhile: offer to reload the server's version
        askReload(modal, t, () => {
          // apply the server's version, even when it equals the cached one (same object: nothing re-renders by itself)
          void query.refetch().then((result) => {
            if (result.data === undefined) return
            const state = config.fromDetail(result.data)
            setApplied({ source: result.data, state })
            setHeaderState(state.header)
            setLinesState(state.lines)
            setErrors(NO_ERRORS)
            setFormVersion((v) => v + 1)
          })
        })
      } else if (intercept?.(error) !== true) showError(error)
      return null
    } finally {
      setBusy(false)
    }
  }

  async function save(): Promise<Detail | null> {
    try {
      await form.validateFields()
    } catch {
      return null // the form shows its own messages
    }
    const body = config.toRequest(header, lines)
    const id = idRef.current
    // versions only go up: the newest of the loaded and the last answered detail
    const versions = [query.data, latest.current]
      .map((d) => (d as { version?: number } | undefined)?.version)
      .filter((v): v is number => typeof v === 'number')
    const version = versions.length === 0 ? undefined : Math.max(...versions)
    const saved = await run(() =>
      id === null ? config.create(body) : config.update(id, withVersion(body as object, version) as Request),
    )
    if (saved === null) return null
    showDetail(saved)
    void message.success(t('documents.actions.saved'))
    if (id === null) {
      idRef.current = config.idOf(saved)
      guard.allowNextNavigation()
      config.onCreated(saved)
    }
    return saved
  }

  async function validate(flags?: ValidateFlags, intercept?: (error: unknown) => boolean): Promise<Detail | null> {
    const id = idRef.current
    if (id === null) return null
    const done = await run(() => config.validate(id, flags), intercept)
    if (done !== null) showDetail(done)
    return done
  }

  async function cancel(reason: string): Promise<boolean> {
    const id = idRef.current
    if (id === null || config.cancel === undefined) return false
    const cancelFn = config.cancel
    const done = await run(() => cancelFn(id, reason))
    if (done === null) return false
    showDetail(done)
    return true
  }

  async function remove(): Promise<boolean> {
    const id = idRef.current
    if (id === null) return false
    const ok = await run(async () => {
      await config.remove(id)
      return true
    })
    if (ok === null) return false
    refreshLists()
    guard.allowNextNavigation()
    config.onDeleted()
    return true
  }

  return {
    detail: query.data,
    isNew: config.id === null,
    loading: config.id !== null && query.isPending,
    loadError: query.error,
    form,
    formProps: {
      form,
      onValuesChange: (_changed, all) => setHeaderState((prev) => ({ ...prev, ...all })),
    },
    header,
    setHeader: (patch) => {
      form.setFieldsValue(patch as Parameters<FormInstance<Header>['setFieldsValue']>[0])
      setHeaderState((prev) => ({ ...prev, ...patch }))
    },
    lines,
    setLines: (update) => setLinesState((prev) => update(prev)),
    updateLine: (index, patch) =>
      setLinesState((prev) => prev.map((line, i) => (i === index ? { ...line, ...patch } : line))),
    removeLine: (index) => setLinesState((prev) => prev.filter((_, i) => i !== index)),
    dirty,
    busy,
    errors,
    showError,
    showDetail,
    save,
    validate,
    cancel,
    remove,
  }
}
