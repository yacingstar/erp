/** Printing documents from the SPA: the PDF URLs of the backend (report 18) and opening them. */

export type PrintLanguage = 'FR' | 'AR' | 'BILINGUAL'

export const PRINT_LANGUAGES: PrintLanguage[] = ['FR', 'AR', 'BILINGUAL']

/**
 * The URL of a document's PDF: `/api/<module>/documents/{id}/pdf?lang=fr|ar|bilingual[&prices=false]`. The SPA
 * opens it in a new tab: the browser sends the session cookie (a GET needs no CSRF token), shows the PDF and lets
 * the user print it.
 */
export function pdfUrl(documentPath: string, language: PrintLanguage, prices = true): string {
  const params = new URLSearchParams({ lang: language.toLowerCase() })
  if (!prices) params.set('prices', 'false')
  return `/api${documentPath}/pdf?${params.toString()}`
}

/** Opens a URL in a new tab (the PDF viewer of the browser). */
export function openInNewTab(url: string): void {
  window.open(url, '_blank', 'noopener')
}
