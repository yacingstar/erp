import { describe, expect, it } from 'vitest'
import { buildListQuery, sortParam, type ListState } from './listQuery'

const base: ListState = { search: '', status: 'active', page: 0, size: 50, sort: null, filters: {} }

describe('list query string', () => {
  it('defaults: status active, first page of 50, no search, no sort', () => {
    expect(buildListQuery(base)).toBe('status=active&page=0&size=50')
  })

  it('sends the trimmed search as q, the status, the page (0-based), the size and the sort', () => {
    const query = buildListQuery({
      ...base,
      search: '  riz 5kg ',
      status: 'archived',
      page: 2,
      size: 20,
      sort: { field: 'nameFr', order: 'desc' },
    })
    const params = new URLSearchParams(query)
    expect(params.get('q')).toBe('riz 5kg')
    expect(params.get('status')).toBe('archived')
    expect(params.get('page')).toBe('2')
    expect(params.get('size')).toBe('20')
    expect(params.get('sort')).toBe('nameFr,desc')
  })

  it('an ascending sort is just the field', () => {
    expect(sortParam({ field: 'code', order: 'asc' })).toBe('code')
    expect(sortParam({ field: 'code', order: 'desc' })).toBe('code,desc')
  })

  it('adds the extra filters, but not the empty ones', () => {
    const params = new URLSearchParams(
      buildListQuery({ ...base, filters: { familyId: 3, wilaya: undefined, priceLevelId: null, other: '' } }),
    )
    expect(params.get('familyId')).toBe('3')
    expect(params.has('wilaya')).toBe(false)
    expect(params.has('priceLevelId')).toBe(false)
    expect(params.has('other')).toBe(false)
  })

  it('a small list (not paged) sends no page, size or sort', () => {
    expect(buildListQuery({ ...base, search: 'tva', sort: { field: 'code', order: 'asc' } }, { paged: false })).toBe(
      'q=tva&status=active',
    )
  })

  it('special characters in the search are encoded (%, _, accents, +)', () => {
    const query = buildListQuery({ ...base, search: '50% café+' })
    expect(new URLSearchParams(query).get('q')).toBe('50% café+')
    expect(query).not.toContain('50% ') // the raw % and space are not in the URL
  })
})
