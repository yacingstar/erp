/**
 * Optimistic locking (backend V22): every PUT of a form sends the `version` it was loaded with. If someone else saved
 * the same row in between, the server answers 409 STALE_VERSION instead of silently overwriting their work. The screen
 * then asks « Ce document a été modifié par quelqu'un d'autre : recharger ? »: OK reloads the server's version (the
 * changes typed on screen are lost on purpose: they were made on an old version), Cancel keeps the screen as it is.
 */
import type { App } from 'antd'
import type { TFunction } from 'i18next'
import { ApiError } from './client'

type ModalApi = ReturnType<typeof App.useApp>['modal']

export function isStaleVersion(error: unknown): boolean {
  return error instanceof ApiError && error.code === 'STALE_VERSION'
}

/** Shows the « recharger ? » question; `reload` is called on OK. */
export function askReload(modal: ModalApi, t: TFunction, reload: () => void): void {
  modal.confirm({
    title: t('stale.title'),
    content: t('stale.text'),
    okText: t('stale.reload'),
    cancelText: t('common.cancel'),
    onOk: reload,
  })
}

/** The body of a PUT with the version of the row as it was loaded. */
export function withVersion<T extends object>(body: T, version: number | undefined): T & { version?: number } {
  return version === undefined ? body : { ...body, version }
}
