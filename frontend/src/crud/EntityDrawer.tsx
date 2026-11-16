import { Alert, App, Button, Drawer, Flex, Form, Skeleton, Tabs, type FormInstance } from 'antd'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { askReload, isStaleVersion } from '../api/staleVersion'
import { directionOf, isLanguage } from '../i18n'
import { errorMessage } from '../i18n/errorMessage'
import { applyServerError, type FieldMap } from './formErrors'

/** An extra tab next to the form (packagings, prices...). It has its own buttons: the drawer's Save is not shown. */
export interface DrawerTab {
  key: string
  label: ReactNode
  /** greyed out (e.g. while the record does not exist yet) */
  disabled?: boolean
  children: ReactNode
}

export interface EntityDrawerProps<Values, Saved> {
  open: boolean
  /** closes the drawer (called after the "unsaved changes" confirmation, if one was needed) */
  onClose: () => void
  title: ReactNode
  /**
   * Identifies what is being edited: 'new' or `edit-${id}`. The form starts from scratch when it changes.
   * Opening the drawer again also starts from scratch (the drawer destroys its content on close).
   */
  formKey: string
  /** values of the form fields at the start (a row loaded from the API, or the defaults of a new row) */
  initialValues: Partial<Values>
  /** true while the row to edit is still being loaded: a skeleton is shown instead of the form */
  loading?: boolean
  /** the loading failed: an alert is shown instead of the form */
  loadError?: unknown
  /** true: no editing (the user has no edit permission): fields disabled, no Save button */
  readOnly?: boolean
  /** Sends the values to the API; its answer goes to `onSaved`. Throw / reject = the server refused. */
  save: (values: Values) => Promise<Saved>
  onSaved: (saved: Saved) => void
  /** where DUPLICATE_NAME etc. go when the field is not called `name` (see formErrors.ts) */
  fieldMap?: FieldMap
  /** drawer width in px (never wider than the screen) */
  width?: number
  /** the form fields (Form.Item ...). `form` is the antd form, for fields that depend on other fields. */
  children: (form: FormInstance<Values>) => ReactNode
  /** extra tabs after the form tab: the form is then the first tab, called `formTabLabel` */
  extraTabs?: DrawerTab[]
  formTabLabel?: ReactNode
  /** unsaved work in an extra tab (e.g. the price grid): closing asks for confirmation too */
  extraDirty?: boolean
  /** a text above the buttons (e.g. "save the product first to add packagings") */
  footerNote?: ReactNode
  /**
   * The save was refused with 409 STALE_VERSION (someone else saved the row meanwhile, V22): « recharger ? » → this
   * reloads the row (resolves once it is loaded) and the form starts again from the server's version.
   */
  onReload?: () => Promise<unknown>
}

const FORM_TAB = 'form'

/**
 * The side form of master data: an antd Drawer with a Form, in create or edit mode.
 *  - "unsaved changes" confirmation when closing a form that was modified (button, ✕, mask, Esc);
 *  - the server's answer to a refused save is shown where it belongs: under the field (VALIDATION_ERROR,
 *    DUPLICATE_CODE ...) or as an alert (see formErrors.ts);
 *  - opens on the end side of the screen (right in French, left in Arabic);
 *  - the content is destroyed on close, so the next opening never shows old values.
 * Usage: see ReferenceDataPage.tsx (the smallest) or ProductForm.tsx (with tabs).
 */
export function EntityDrawer<Values, Saved>(props: EntityDrawerProps<Values, Saved>) {
  const { t, i18n } = useTranslation()
  const { modal } = App.useApp()
  const [dirty, setDirty] = useState(false)
  const [saving, setSaving] = useState(false)
  const [activeTab, setActiveTab] = useState(FORM_TAB)
  const [reloads, setReloads] = useState(0)
  const submitRef = useRef<() => void>(() => {})

  const language = isLanguage(i18n.language) ? i18n.language : 'fr'
  const hasTabs = props.extraTabs !== undefined && props.extraTabs.length > 0

  function requestClose() {
    if (!dirty && props.extraDirty !== true) {
      props.onClose()
      return
    }
    modal.confirm({
      title: t('drawer.discardTitle'),
      content: t('drawer.discardText'),
      okText: t('drawer.discard'),
      okButtonProps: { danger: true },
      cancelText: t('drawer.keepEditing'),
      onOk: props.onClose,
    })
  }

  const formContent = props.loadError ? (
    <Alert type="error" showIcon title={errorMessage(t, props.loadError)} />
  ) : props.loading ? (
    <Skeleton active paragraph={{ rows: 8 }} />
  ) : (
    <DrawerForm
      key={`${props.formKey}-${reloads}`}
      {...props}
      onStale={() =>
        askReload(modal, t, () => {
          void (props.onReload?.() ?? Promise.resolve()).then(() => {
            setDirty(false)
            setReloads((n) => n + 1)
          })
        })
      }
      onDirty={setDirty}
      onSaving={setSaving}
      onFieldErrors={() => setActiveTab(FORM_TAB)}
      registerSubmit={(submit) => {
        submitRef.current = submit
      }}
    />
  )

  const canSave = !props.readOnly && !props.loading && !props.loadError && (!hasTabs || activeTab === FORM_TAB)

  return (
    <Drawer
      open={props.open}
      onClose={requestClose}
      title={props.title}
      size={props.width ?? 560}
      placement={directionOf(language) === 'rtl' ? 'left' : 'right'}
      destroyOnHidden
      maskClosable={!dirty && props.extraDirty !== true}
      afterOpenChange={(open) => {
        if (!open) {
          setDirty(false)
          setActiveTab(FORM_TAB)
        }
      }}
      styles={{ wrapper: { maxWidth: '100vw' } }}
      footer={
        <Flex vertical gap={8}>
          {props.footerNote}
          <Flex justify="end" gap={8}>
            <Button onClick={requestClose}>{props.readOnly ? t('common.close') : t('common.cancel')}</Button>
            {canSave && (
              <Button type="primary" loading={saving} onClick={() => submitRef.current()}>
                {t('common.save')}
              </Button>
            )}
          </Flex>
        </Flex>
      }
    >
      {hasTabs ? (
        <Tabs
          activeKey={activeTab}
          onChange={setActiveTab}
          items={[
            { key: FORM_TAB, label: props.formTabLabel ?? t('drawer.general'), children: formContent, forceRender: true },
            ...props.extraTabs!.map((tab) => ({
              key: tab.key,
              label: tab.label,
              disabled: tab.disabled,
              children: tab.children,
            })),
          ]}
        />
      ) : (
        formContent
      )}
    </Drawer>
  )
}

interface DrawerFormProps<Values, Saved> extends EntityDrawerProps<Values, Saved> {
  onDirty: (dirty: boolean) => void
  onSaving: (saving: boolean) => void
  onFieldErrors: () => void
  /** gives the drawer the function that submits this form (its footer Save button calls it) */
  registerSubmit: (submit: () => void) => void
  onStale: () => void
}

/** The antd Form of the drawer. One instance per opening (the `key` is the drawer's formKey). */
function DrawerForm<Values, Saved>(props: DrawerFormProps<Values, Saved>) {
  const { t } = useTranslation()
  const { message } = App.useApp()
  const [form] = Form.useForm<Values>()
  const [alertText, setAlertText] = useState<string | null>(null)

  const { registerSubmit } = props
  useEffect(() => registerSubmit(() => form.submit()), [form, registerSubmit])

  async function submit(values: Values) {
    setAlertText(null)
    props.onSaving(true)
    try {
      const saved = await props.save(values)
      props.onDirty(false)
      void message.success(t('drawer.saved'))
      props.onSaved(saved)
    } catch (error) {
      if (isStaleVersion(error)) {
        props.onStale()
        return
      }
      const alert = applyServerError(form, t, error, props.fieldMap)
      setAlertText(alert)
      props.onFieldErrors()
    } finally {
      props.onSaving(false)
    }
  }

  return (
    <Form<Values>
      form={form}
      layout="vertical"
      disabled={props.readOnly}
      initialValues={props.initialValues as never}
      onValuesChange={() => props.onDirty(true)}
      onFinish={(values) => void submit(values)}
      scrollToFirstError
    >
      {alertText !== null && (
        <Alert type="error" showIcon title={alertText} style={{ marginBottom: 16 }} />
      )}
      {props.children(form)}
    </Form>
  )
}
