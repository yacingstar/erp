/**
 * Exact decimal numbers for money calculations (like Java's BigDecimal, much smaller): a BigInt of "units" and a
 * scale (number of decimals). 12.34 = { units: 1234n, scale: 2 }.
 *
 * Why not plain JS numbers: they are binary, so 2.345 is really 2.34499999..., and rounding it "half up" to 2
 * decimals gives 2.34 instead of 2.35. The backend computes with BigDecimal; the live preview must give EXACTLY the
 * same cents, so it computes the same way. Used by totals.ts only.
 */
export class Decimal {
  readonly units: bigint
  readonly scale: number

  private constructor(units: bigint, scale: number) {
    this.units = units
    this.scale = scale
  }

  static readonly ZERO = new Decimal(0n, 0)

  /** "12,5", "12.5", "-3", 12.5 -> a Decimal. null / undefined / '' -> 0. Throws on anything else. */
  static of(value: string | number | null | undefined): Decimal {
    if (value === null || value === undefined || value === '') return Decimal.ZERO
    let text = typeof value === 'number' ? numberText(value) : value.trim().replace(',', '.')
    const match = /^(-?)(\d*)(?:\.(\d*))?$/.exec(text)
    if (match === null || (match[2] === '' && (match[3] ?? '') === '')) {
      throw new Error(`not a decimal number: ${String(value)}`)
    }
    const fraction = match[3] ?? ''
    text = `${match[1]}${match[2] === '' ? '0' : match[2]}${fraction}`
    return new Decimal(BigInt(text), fraction.length)
  }

  signum(): number {
    return this.units > 0n ? 1 : this.units < 0n ? -1 : 0
  }

  add(other: Decimal): Decimal {
    const scale = Math.max(this.scale, other.scale)
    return new Decimal(this.rescaled(scale) + other.rescaled(scale), scale)
  }

  subtract(other: Decimal): Decimal {
    const scale = Math.max(this.scale, other.scale)
    return new Decimal(this.rescaled(scale) - other.rescaled(scale), scale)
  }

  multiply(other: Decimal): Decimal {
    return new Decimal(this.units * other.units, this.scale + other.scale)
  }

  /** this / 100, exact (only the scale changes). */
  percent(): Decimal {
    return new Decimal(this.units, this.scale + 2)
  }

  /** this / other with `scale` decimals, cut toward zero (Java RoundingMode.DOWN). */
  divideDown(other: Decimal, scale: number): Decimal {
    if (other.units === 0n) throw new Error('division by zero')
    const numerator = this.units * 10n ** BigInt(scale + other.scale)
    const denominator = other.units * 10n ** BigInt(this.scale)
    return new Decimal(numerator / denominator, scale) // BigInt division cuts toward zero
  }

  /** Rounded to `scale` decimals, half away from zero (Java RoundingMode.HALF_UP). */
  roundHalfUp(scale: number): Decimal {
    if (scale >= this.scale) return new Decimal(this.rescaled(scale), scale)
    const factor = 10n ** BigInt(this.scale - scale)
    const quotient = this.units / factor
    const remainder = this.units % factor
    const abs = remainder < 0n ? -remainder : remainder
    const up = abs * 2n >= factor ? (this.units < 0n ? -1n : 1n) : 0n
    return new Decimal(quotient + up, scale)
  }

  /** Cut down to `scale` decimals (toward zero, Java RoundingMode.DOWN). */
  roundDown(scale: number): Decimal {
    if (scale >= this.scale) return new Decimal(this.rescaled(scale), scale)
    return new Decimal(this.units / 10n ** BigInt(this.scale - scale), scale)
  }

  compareTo(other: Decimal): number {
    const scale = Math.max(this.scale, other.scale)
    const a = this.rescaled(scale)
    const b = other.rescaled(scale)
    return a < b ? -1 : a > b ? 1 : 0
  }

  max(other: Decimal): Decimal {
    return this.compareTo(other) >= 0 ? this : other
  }

  /** Plain text with exactly the current scale: "1234.50", "-0.10", "3". */
  toString(): string {
    const negative = this.units < 0n
    const digits = (negative ? -this.units : this.units).toString().padStart(this.scale + 1, '0')
    const integer = digits.slice(0, digits.length - this.scale)
    const fraction = digits.slice(digits.length - this.scale)
    return (negative ? '-' : '') + integer + (this.scale > 0 ? '.' + fraction : '')
  }

  /** As a JS number (for display only, never for further calculations). */
  toNumber(): number {
    return Number(this.toString())
  }

  private rescaled(scale: number): bigint {
    return this.units * 10n ** BigInt(scale - this.scale)
  }
}

/** A JS number as plain decimal text, also for 1e-7 or 1e21 (String() would give the exponent form). */
function numberText(value: number): string {
  if (!Number.isFinite(value)) throw new Error(`not a decimal number: ${value}`)
  const text = String(value)
  return text.includes('e') ? value.toFixed(20).replace(/\.?0+$/, '') : text
}
