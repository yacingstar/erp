/**
 * Server errors of a save -> where to show them.
 *
 *  - VALIDATION_ERROR (details.fields = { field: reason })   -> under each field named in the answer
 *  - DUPLICATE_CODE                                          -> under the `code` field
 *  - DUPLICATE_BARCODE                                       -> under the `barcode` field
 *  - DUPLICATE_NAME                                          -> under the `name` field
 *  - INVALID_REFERENCE (details.field)                       -> under that field (familyId, priceLevelId...)
 *  - LOGIN_TAKEN (details.field = phone | email)             -> under that field (user form)
 *  - anything else (IN_USE, LAST_ACTIVE_DEPOT, FORBIDDEN, no network...) -> an alert at the top of the form
 *
 * The form fields are named like the fields of the request body (the backend's field names), so the names in the
 * answer match. `fieldMap` changes the target of a code for one form: a unit has no `name` field but `nameFr`:
 * { DUPLICATE_NAME: 'nameFr' }.
 */
import type { FormInstance } from 'antd'
import type { TFunction } from 'i18next'
import { ApiError } from '../api/client'
import { errorMessage } from '../i18n/errorMessage'

export interface FieldError {
  name: string
  message: string
}

export interface MappedError {
  fieldErrors: FieldError[]
  /** text for an alert above the form; null when every error found its field */
  alert: string | null
}

export type FieldMap = Partial<Record<'DUPLICATE_CODE' | 'DUPLICATE_BARCODE' | 'DUPLICATE_NAME', string>>

const DEFAULT_FIELD: Required<FieldMap> = {
  DUPLICATE_CODE: 'code',
  DUPLICATE_BARCODE: 'barcode',
  DUPLICATE_NAME: 'name',
}

export function mapServerError(t: TFunction, error: unknown, fieldMap: FieldMap = {}): MappedError {
  if (error instanceof ApiError) {
    if (error.code === 'VALIDATION_ERROR') {
      const fields = error.details.fields
      if (typeof fields === 'object' && fields !== null && Object.keys(fields).length > 0) {
        const message = t('validation.invalid')
        return { fieldErrors: Object.keys(fields).map((name) => ({ name, message })), alert: null }
      }
    }
    if (error.code === 'DUPLICATE_CODE' || error.code === 'DUPLICATE_BARCODE' || error.code === 'DUPLICATE_NAME') {
      const name = fieldMap[error.code] ?? DEFAULT_FIELD[error.code]
      return { fieldErrors: [{ name, message: errorMessage(t, error) }], alert: null }
    }
    if ((error.code === 'INVALID_REFERENCE' || error.code === 'LOGIN_TAKEN') && typeof error.details.field === 'string') {
      return { fieldErrors: [{ name: error.details.field, message: errorMessage(t, error) }], alert: null }
    }
  }
  return { fieldErrors: [], alert: errorMessage(t, error) }
}

/** Puts the field errors on the form; returns the text for the alert (null if there is none). */
export function applyServerError<Values>(
  form: Pick<FormInstance<Values>, 'setFields'>,
  t: TFunction,
  error: unknown,
  fieldMap: FieldMap = {},
): string | null {
  const { fieldErrors, alert } = mapServerError(t, error, fieldMap)
  if (fieldErrors.length > 0) {
    // the field names come from the server: they are the names of the form fields (same as the API request)
    form.setFields(
      fieldErrors.map(({ name, message }) => ({ name, errors: [message] })) as Parameters<
        FormInstance<Values>['setFields']
      >[0],
    )
  }
  return alert
}
