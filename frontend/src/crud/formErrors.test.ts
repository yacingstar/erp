import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client'
import i18n from '../i18n'
import { applyServerError, mapServerError } from './formErrors'

const t = i18n.t.bind(i18n)

describe('server error -> form field', () => {
  it('VALIDATION_ERROR: one error under each field named in details.fields', () => {
    const error = new ApiError(400, 'VALIDATION_ERROR', 'x', { fields: { nameFr: 'must not be blank', taxRateId: 'must not be null' } })
    const mapped = mapServerError(t, error)
    expect(mapped.fieldErrors.map((e) => e.name)).toEqual(['nameFr', 'taxRateId'])
    expect(mapped.alert).toBeNull()
  })

  it('VALIDATION_ERROR without any field is an alert', () => {
    const mapped = mapServerError(t, new ApiError(400, 'VALIDATION_ERROR', 'x', {}))
    expect(mapped.fieldErrors).toEqual([])
    expect(mapped.alert).toBe(i18n.t('errors.VALIDATION_ERROR'))
  })

  it('DUPLICATE_CODE -> the code field', () => {
    const mapped = mapServerError(t, new ApiError(409, 'DUPLICATE_CODE', 'x', { field: 'code', value: 'P1' }))
    expect(mapped.fieldErrors).toEqual([{ name: 'code', message: i18n.t('errors.DUPLICATE_CODE') }])
    expect(mapped.alert).toBeNull()
  })

  it('DUPLICATE_BARCODE -> the barcode field', () => {
    const mapped = mapServerError(t, new ApiError(409, 'DUPLICATE_BARCODE', 'x', { field: 'barcode' }))
    expect(mapped.fieldErrors).toEqual([{ name: 'barcode', message: i18n.t('errors.DUPLICATE_BARCODE') }])
  })

  it('DUPLICATE_NAME -> the name field, or the field of the form (fieldMap)', () => {
    const error = new ApiError(409, 'DUPLICATE_NAME', 'x', {})
    expect(mapServerError(t, error).fieldErrors[0].name).toBe('name')
    expect(mapServerError(t, error, { DUPLICATE_NAME: 'nameFr' }).fieldErrors[0].name).toBe('nameFr')
  })

  it('INVALID_REFERENCE -> the field it names (familyId...)', () => {
    const mapped = mapServerError(t, new ApiError(400, 'INVALID_REFERENCE', 'x', { field: 'familyId', id: '9' }))
    expect(mapped.fieldErrors).toEqual([{ name: 'familyId', message: i18n.t('errors.INVALID_REFERENCE') }])
  })

  it('every other error is an alert with the translated message (IN_USE shows what uses it)', () => {
    const inUse = mapServerError(t, new ApiError(409, 'IN_USE', 'x', { usedBy: { products: 3, customers: 2 } }))
    expect(inUse.fieldErrors).toEqual([])
    expect(inUse.alert).toContain('produits : 3')
    expect(inUse.alert).toContain('clients : 2')

    expect(mapServerError(t, new ApiError(409, 'LAST_ACTIVE_DEPOT', 'x')).alert).toBe(i18n.t('errors.LAST_ACTIVE_DEPOT'))
    expect(mapServerError(t, new ApiError(0, 'NETWORK_ERROR', 'x')).alert).toBe(i18n.t('errors.SERVER_UNAVAILABLE'))
    expect(mapServerError(t, new Error('boom')).alert).toBe(i18n.t('errors.UNKNOWN'))
  })

  it('applyServerError puts the field errors on the form and returns the alert text', () => {
    const form = { setFields: vi.fn() }
    expect(applyServerError(form, t, new ApiError(409, 'DUPLICATE_CODE', 'x'))).toBeNull()
    expect(form.setFields).toHaveBeenCalledWith([{ name: 'code', errors: [i18n.t('errors.DUPLICATE_CODE')] }])

    const other = { setFields: vi.fn() }
    expect(applyServerError(other, t, new ApiError(403, 'FORBIDDEN', 'x'))).toBe(i18n.t('errors.FORBIDDEN'))
    expect(other.setFields).not.toHaveBeenCalled()
  })
})
