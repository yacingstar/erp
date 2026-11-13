import { describe, expect, it } from 'vitest'
import { returnState, safeReturnPath } from './returnTo'

describe('return to the page first asked', () => {
  it('remembers an /app URL with its query and hash', () => {
    expect(returnState({ pathname: '/app/masterdata/products', search: '?q=riz', hash: '' })).toEqual({
      from: '/app/masterdata/products?q=riz',
    })
    expect(returnState({ pathname: '/app', search: '', hash: '' })).toEqual({ from: '/app' })
  })

  it('does not remember pages outside /app (login, company picker, other)', () => {
    expect(returnState({ pathname: '/login', search: '', hash: '' })).toBeUndefined()
    expect(returnState({ pathname: '/select-company', search: '', hash: '' })).toBeUndefined()
    expect(returnState({ pathname: '/application', search: '', hash: '' })).toBeUndefined()
  })

  it('accepts only safe /app paths from the router state', () => {
    expect(safeReturnPath({ from: '/app/stock' })).toBe('/app/stock')
    expect(safeReturnPath({ from: '/app' })).toBe('/app')
    expect(safeReturnPath(null)).toBeNull()
    expect(safeReturnPath(undefined)).toBeNull()
    expect(safeReturnPath({})).toBeNull()
    expect(safeReturnPath({ from: 12 })).toBeNull()
    expect(safeReturnPath({ from: '//evil.example/app' })).toBeNull()
    expect(safeReturnPath({ from: 'https://evil.example/app' })).toBeNull()
    expect(safeReturnPath({ from: '/login' })).toBeNull()
    expect(safeReturnPath({ from: '/appendix' })).toBeNull()
  })
})
