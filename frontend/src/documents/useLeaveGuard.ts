import { App } from 'antd'
import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { useBlocker } from 'react-router'

/**
 * "You have unsaved changes": while `dirty` is true, leaving the page asks first.
 *  - inside the app (menu, back button): react-router's blocker + a confirm dialog (Quitter / Rester);
 *  - closing the tab or reloading: the browser's own question (beforeunload).
 * Returns `allowNextNavigation()`: call it just before navigating on purpose (after a save, to the new URL).
 * Needs a data router (createBrowserRouter in the app, createMemoryRouter in tests).
 */
export function useLeaveGuard(dirty: boolean): { allowNextNavigation: () => void } {
  const { t } = useTranslation()
  const { modal } = App.useApp()
  const dirtyRef = useRef(dirty)
  const skipRef = useRef(false)
  useEffect(() => {
    dirtyRef.current = dirty
    if (!dirty) skipRef.current = false
  }, [dirty])

  const blocker = useBlocker(({ currentLocation, nextLocation }) => {
    if (skipRef.current) {
      skipRef.current = false
      return false
    }
    return dirtyRef.current && currentLocation.pathname !== nextLocation.pathname
  })

  // one dialog per blocked navigation (the blocker object changes at every render)
  const asking = useRef(false)
  useEffect(() => {
    if (blocker.state !== 'blocked' || asking.current) return
    asking.current = true
    modal.confirm({
      title: t('drawer.discardTitle'),
      content: t('drawer.discardText'),
      okText: t('drawer.discard'),
      cancelText: t('drawer.keepEditing'),
      okButtonProps: { danger: true },
      onOk: () => {
        asking.current = false
        blocker.proceed()
      },
      onCancel: () => {
        asking.current = false
        blocker.reset()
      },
    })
  }, [blocker, modal, t])

  useEffect(() => {
    if (!dirty) return
    const onBeforeUnload = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', onBeforeUnload)
    return () => window.removeEventListener('beforeunload', onBeforeUnload)
  }, [dirty])

  return {
    allowNextNavigation: () => {
      skipRef.current = true
    },
  }
}
