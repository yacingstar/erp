import { describe, expect, it } from 'vitest'
// The SAME file is read by the backend test DocumentTotalsVectorTests.java: both calculators must give these numbers.
import vectors from '../../../testdata/document-totals.json'
import { Decimal } from './decimal'
import { computeTotals, lineTotalHt, spread, type StampDutyRule, type TotalsInput } from './totals'

interface VectorCase {
  name: string
  input: {
    lines: { quantity: string; unitPriceHt: string; discountPct: string; taxRatePct: string }[]
    globalDiscountPct: string | null
    customerTvaExempt: boolean
    customerIfu: boolean
    companyIfu: boolean
    stampDuty: StampDutyRule
  }
  expected: ReturnType<typeof computeTotals>
}

const cases = (vectors as unknown as { cases: VectorCase[] }).cases

describe('shared totals vectors (testdata/document-totals.json)', () => {
  it('the file is found and has the rounding edge cases', () => {
    expect(cases.length).toBeGreaterThan(20)
    expect(cases.map((c) => c.name).join('\n')).toContain('2.345 -> 2.35')
  })

  it.each(cases.map((c) => [c.name, c] as const))('%s', (_name, c) => {
    // the result is compared as TEXT, so the 2 decimals are checked too ("357.00", not "357")
    expect(computeTotals(c.input as TotalsInput)).toEqual(c.expected)
  })
})

describe('the TypeScript calculator itself', () => {
  it('accepts what a form gives: numbers, "12,5", null', () => {
    expect(lineTotalHt(3, 33.3333)).toBe('100.00')
    expect(lineTotalHt('1,5', '10,005', null)).toBe('15.01')
    expect(lineTotalHt(null, 10)).toBe('0.00')
    // the float trap: 1.005 x 1 in JS is 1.00499999...; exact decimals give 1.01 (HALF_UP), like the backend
    expect(lineTotalHt(1, 1.005)).toBe('1.01')
  })

  it('spreads to the cent, missing cents to the largest remainders', () => {
    const parts = spread(Decimal.of('10.00'), [Decimal.of(1), Decimal.of(1), Decimal.of(1)])
    expect(parts.map(String)).toEqual(['3.34', '3.33', '3.33'])
  })

  it('refuses text that is not a number', () => {
    expect(() => Decimal.of('abc')).toThrow()
    expect(() => Decimal.of('-')).toThrow()
  })
})
