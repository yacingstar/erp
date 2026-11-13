/**
 * Client-side validation rules for antd Form.Item, the same as the backend (the backend answers VALIDATION_ERROR
 * if they differ, and the form shows that too: see formErrors.ts). Messages are translated (validation.*).
 */
import type { TFunction } from 'i18next'
import type { Rule } from 'antd/es/form'
import { decimalPlaces } from '../format/number'

/** Maximum text lengths (FieldLimits.java in the backend). */
export const LIMITS = { CODE: 50, BARCODE: 50, NAME: 200, TEXT: 500, NOTES: 2000 } as const

/** A text that must not be empty or only spaces. */
export const required = (t: TFunction): Rule => ({
  required: true,
  whitespace: true,
  message: t('validation.required'),
})

/** A field that must be chosen / filled (not a text): select, number, date. */
export const requiredValue = (t: TFunction): Rule => ({ required: true, message: t('validation.required') })

export const maxLength = (t: TFunction, max: number): Rule => ({
  max,
  message: t('validation.maxLength', { max }),
})

export const email = (t: TFunction): Rule => ({ type: 'email', message: t('validation.email') })

export interface DecimalRuleOptions {
  required?: boolean
  /** smallest allowed value */
  min?: number
  /** true: the value must be strictly above `min` (a quantity per packaging must be > 0) */
  minExclusive?: boolean
  max?: number
  /** how many digits after the separator: 2 for amounts, 4 for prices, 3 for quantities */
  maxDecimals: number
}

/**
 * Rule for a DecimalInput (value = number, null when empty, NaN when the text is not a number).
 * Decimals are counted on the number itself ("1,100" is 1.1: one decimal), like the backend (@Digits).
 */
export function decimalRule(t: TFunction, options: DecimalRuleOptions): Rule {
  return {
    validator: (_rule, value: number | null | undefined) => {
      if (value === null || value === undefined) {
        return options.required ? Promise.reject(new Error(t('validation.required'))) : Promise.resolve()
      }
      if (Number.isNaN(value)) return Promise.reject(new Error(t('validation.number')))
      if (options.min !== undefined && (options.minExclusive ? value <= options.min : value < options.min)) {
        return Promise.reject(
          new Error(t(options.minExclusive ? 'validation.greaterThan' : 'validation.atLeast', { min: options.min })),
        )
      }
      if (options.max !== undefined && value > options.max) {
        return Promise.reject(new Error(t('validation.atMost', { max: options.max })))
      }
      if (decimalPlaces(String(value)) > options.maxDecimals) {
        return Promise.reject(new Error(t('validation.maxDecimals', { max: options.maxDecimals })))
      }
      return Promise.resolve()
    },
  }
}
