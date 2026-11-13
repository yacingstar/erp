import { Input, type InputProps } from 'antd'
import { useState } from 'react'
import { parseDecimal, toInputText } from '../format/number'

export interface DecimalInputProps extends Omit<InputProps, 'value' | 'defaultValue' | 'onChange' | 'type'> {
  /** The number (null / undefined = empty). Works as an antd Form.Item field: `value` and `onChange` are injected. */
  value?: number | null
  /**
   * null when the field is emptied, a number when the text is a number, NaN when the text is not a number
   * (the field's validation rule, see crud/rules.ts, turns NaN into an error message).
   */
  onChange?: (value: number | null) => void
}

/**
 * Text field for amounts, prices, quantities and rates. It accepts "," and "." as decimal separator (and spaces,
 * and Arabic-Indic digits), keeps what the user typed while he types ("12," stays "12,"), and gives the form a
 * real number. Use it with `decimalRule(...)` from crud/rules.ts to check decimals / limits.
 */
export function DecimalInput({ value, onChange, ...props }: DecimalInputProps) {
  const [text, setText] = useState(() => toInputText(value))

  // The form changed the value from outside (reset, other record): show it. Not while the text means the same number.
  const typed = parseDecimal(text)
  const outside = value ?? null
  if (!Object.is(typed, outside)) {
    setText(toInputText(value))
  }

  return (
    <Input
      inputMode="decimal"
      autoComplete="off"
      {...props}
      value={text}
      onChange={(event) => {
        setText(event.target.value)
        onChange?.(parseDecimal(event.target.value))
      }}
    />
  )
}
