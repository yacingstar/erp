import { beforeEach, describe, expect, it } from 'vitest'
import { changeLanguage } from '../i18n'
import {
  decimalPlaces,
  formatAmount,
  formatMoney,
  formatPrice,
  formatQuantity,
  formatRate,
  parseDecimal,
  roundTo,
  toInputText,
} from './number'

const NBSP = ' '

beforeEach(async () => {
  await changeLanguage('fr')
})

describe('showing numbers', () => {
  it('amounts have 2 decimals and group the thousands: 1 234,56', () => {
    expect(formatAmount(1234.56)).toBe(`1${NBSP}234,56`)
    expect(formatAmount(1234.5)).toBe(`1${NBSP}234,50`)
    expect(formatAmount(0)).toBe('0,00')
    expect(formatAmount(1234567.891)).toBe(`1${NBSP}234${NBSP}567,89`)
    expect(formatAmount(-1234.5)).toBe(`-1${NBSP}234,50`)
    expect(formatAmount(-0.001)).toBe('0,00') // no "-0,00"
  })

  it('unit prices keep 2 to 4 decimals, useless zeros are cut', () => {
    expect(formatPrice(35.5)).toBe('35,50')
    expect(formatPrice(35.1234)).toBe('35,1234')
    expect(formatPrice(35.12)).toBe('35,12')
    expect(formatPrice(35.1)).toBe('35,10')
    expect(formatPrice(35.12345)).toBe('35,1235')
    expect(formatPrice(426)).toBe('426,00')
  })

  it('quantities keep up to 3 decimals, useless zeros are cut', () => {
    expect(formatQuantity(12)).toBe('12')
    expect(formatQuantity(12.5)).toBe('12,5')
    expect(formatQuantity(12.345)).toBe('12,345')
    expect(formatQuantity(1000)).toBe(`1${NBSP}000`)
    expect(formatQuantity(0.1 + 0.2)).toBe('0,3') // floating point noise does not show
  })

  it('rates show 0 to 2 decimals', () => {
    expect(formatRate(19)).toBe('19')
    expect(formatRate(9.5)).toBe('9,5')
    expect(formatRate(0)).toBe('0')
  })

  it('an empty value gives an empty text', () => {
    expect(formatAmount(null)).toBe('')
    expect(formatAmount(undefined)).toBe('')
    expect(formatQuantity('')).toBe('')
    expect(formatMoney(null)).toBe('')
    expect(formatPrice('12.5')).toBe('12,50') // a numeric string works too
  })

  it('money = number + currency: "1 234,56 DA" in French and the same digits in Arabic', async () => {
    expect(formatMoney(1234.56)).toBe(`1${NBSP}234,56${NBSP}DA`)
    expect(formatMoney(35.5, 'DZD', 'price')).toBe(`35,50${NBSP}DA`)
    await changeLanguage('ar')
    expect(formatMoney(1234.56)).toBe(`1${NBSP}234,56${NBSP}دج`) // Latin digits in Arabic too
    expect(formatMoney(10, 'EUR')).toBe(`10,00${NBSP}EUR`) // unknown currency: its code
  })
})

describe('reading numbers', () => {
  it('accepts a comma or a dot, spaces and Arabic-Indic digits', () => {
    expect(parseDecimal('12,5')).toBe(12.5)
    expect(parseDecimal('12.5')).toBe(12.5)
    expect(parseDecimal(`1${NBSP}234,56`)).toBe(1234.56)
    expect(parseDecimal(' 1 234.56 ')).toBe(1234.56)
    expect(parseDecimal('٣٫٥')).toBe(3.5)
    expect(parseDecimal('-4')).toBe(-4)
    expect(parseDecimal(',5')).toBe(0.5)
    expect(parseDecimal('12,')).toBe(12) // still typing
  })

  it('empty text is null, nonsense is NaN', () => {
    expect(parseDecimal('')).toBeNull()
    expect(parseDecimal('   ')).toBeNull()
    expect(parseDecimal('abc')).toBeNaN()
    expect(parseDecimal('1,2,3')).toBeNaN()
    expect(parseDecimal('1.2.3')).toBeNaN()
    expect(parseDecimal('12a')).toBeNaN()
  })

  it('counts the decimals typed', () => {
    expect(decimalPlaces('12')).toBe(0)
    expect(decimalPlaces('12,345')).toBe(3)
    expect(decimalPlaces('12.5')).toBe(1)
    expect(decimalPlaces('')).toBe(0)
  })

  it('shows a number in an input with a decimal comma and no grouping', () => {
    expect(toInputText(1234.5)).toBe('1234,5')
    expect(toInputText(null)).toBe('')
  })

  it('rounds half up like the backend: 35.5 x 12 = 426, 1.00005 -> 1.0001', () => {
    expect(roundTo(35.5 * 12, 4)).toBe(426)
    expect(roundTo(1.00005, 4)).toBe(1.0001)
    expect(roundTo(0.1 * 3, 4)).toBe(0.3)
  })
})
