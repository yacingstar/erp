/**
 * The totals of a sales or purchase document: a TypeScript COPY of the backend calculator
 * (backend shared/totals/DocumentTotals.java + Allocation.java, BLUEPRINT Group 3 "Totals calculation rules").
 *
 * What it is for: the LIVE PREVIEW while the user types a document (totals change at each key). The server stays
 * the source of truth: after every save / validate the screen shows the totals the server answered, not these.
 *
 * How it can't drift from the backend: both calculators are tested against the SAME file of test vectors
 * (testdata/document-totals.json at the repo root, read by totals.test.ts and by DocumentTotalsVectorTests.java).
 * If someone changes one rule on one side only, a test fails. Change both, then the vectors.
 *
 * The rules (same words as the Java file):
 *   line total HT   = round(qty x unit price HT x (1 - line discount %), 2)
 *   subtotal HT     = sum of the line totals
 *   global discount = round(subtotal x global %, 2);   total HT = subtotal - global discount
 *   TVA per rate    = round(HT base of that rate after global discount x rate, 2), summed
 *                     (0 when the customer is TVA-exempt or IFU, or the company is IFU)
 *   HT base of a rate = its line totals - its share of the global discount (shares in proportion, to the cent,
 *                     largest remainder: see spread())
 *   stamp duty      = none, a typed amount (purchases), or from brackets: base = HT + TVA, the bracket
 *                     from <= base < to (no "to" = no limit), max(round(base x rate %, 2), minimum); 0 if no bracket
 *   total TTC       = total HT + TVA + stamp duty
 *   rounding        = HALF_UP to 2 decimals, only at the points above. Exact decimals (decimal.ts), never floats.
 *
 * Every output is a string with 2 decimals ("1741.50"), like the JSON of the API.
 */
import { Decimal } from './decimal'

/** A number as the API or a form gives it: 12.5, "12.5"; null / undefined = 0. */
export type DecimalValue = string | number | null | undefined

export interface TotalsLine {
  /** in the line's unit (packaging or base unit), >= 0 */
  quantity: DecimalValue
  /** per that unit, >= 0 */
  unitPriceHt: DecimalValue
  /** 0..100 (null = 0) */
  discountPct?: DecimalValue
  /** 0..100, e.g. 19 */
  taxRatePct: DecimalValue
}

export interface StampDutyBracket {
  amountFrom: DecimalValue
  /** null = no upper limit */
  amountTo: DecimalValue
  ratePct: DecimalValue
  minAmount?: DecimalValue
}

export type StampDutyRule =
  | { kind: 'none' }
  /** purchases: the amount printed on the supplier's bill */
  | { kind: 'fixed'; amount: DecimalValue }
  /** sales INVOICE paid CASH */
  | { kind: 'brackets'; brackets: readonly StampDutyBracket[] }

export interface TotalsInput {
  lines: readonly TotalsLine[]
  globalDiscountPct?: DecimalValue
  customerTvaExempt?: boolean
  customerIfu?: boolean
  companyIfu?: boolean
  stampDuty?: StampDutyRule
}

export interface TaxLine {
  ratePct: string
  baseHt: string
  tva: string
}

export interface TotalsResult {
  /** one per input line, same order */
  lineTotalsHt: string[]
  /** one per distinct rate, by rate ascending */
  taxes: TaxLine[]
  subtotalHt: string
  globalDiscountAmount: string
  totalHt: string
  totalTva: string
  stampDuty: string
  totalTtc: string
}

const HUNDRED = Decimal.of(100)
const ZERO_AMOUNT = Decimal.of('0.00')

/** round(qty x unit price HT x (1 - discount %), 2), as text. */
export function lineTotalHt(quantity: DecimalValue, unitPriceHt: DecimalValue, discountPct?: DecimalValue): string {
  return lineTotal(quantity, unitPriceHt, discountPct).toString()
}

function lineTotal(quantity: DecimalValue, unitPriceHt: DecimalValue, discountPct: DecimalValue): Decimal {
  return Decimal.of(quantity)
    .multiply(Decimal.of(unitPriceHt))
    .multiply(HUNDRED.subtract(Decimal.of(discountPct)))
    .percent()
    .roundHalfUp(2)
}

/** The calculation. Inputs must be valid numbers (the editor turns what is not a number yet into 0). */
export function computeTotals(input: TotalsInput): TotalsResult {
  // line totals, subtotal, sums per rate (rate with 2 decimals, so 19 and 19.00 are one rate)
  const lineTotals: Decimal[] = []
  const sumByRate = new Map<string, { rate: Decimal; sum: Decimal }>()
  let subtotal = ZERO_AMOUNT
  for (const line of input.lines) {
    const total = lineTotal(line.quantity, line.unitPriceHt, line.discountPct)
    lineTotals.push(total)
    subtotal = subtotal.add(total)
    const rate = Decimal.of(line.taxRatePct).roundHalfUp(2)
    const entry = sumByRate.get(rate.toString())
    sumByRate.set(rate.toString(), { rate, sum: (entry?.sum ?? ZERO_AMOUNT).add(total) })
  }

  // global discount
  const globalDiscount = subtotal.multiply(Decimal.of(input.globalDiscountPct)).percent().roundHalfUp(2)
  const totalHt = subtotal.subtract(globalDiscount)

  // TVA per rate, on the base after the global discount
  const rates = [...sumByRate.values()].sort((a, b) => a.rate.compareTo(b.rate))
  const shares = spread(
    globalDiscount,
    rates.map((r) => r.sum),
  )
  const noTva = input.customerTvaExempt === true || input.customerIfu === true || input.companyIfu === true
  let totalTva = ZERO_AMOUNT
  const taxes = rates.map(({ rate, sum }, i) => {
    const base = sum.subtract(shares[i])
    const tva = noTva ? ZERO_AMOUNT : base.multiply(rate).percent().roundHalfUp(2)
    totalTva = totalTva.add(tva)
    return { ratePct: rate.toString(), baseHt: base.toString(), tva: tva.toString() }
  })

  const stamp = stampDuty(input.stampDuty ?? { kind: 'none' }, totalHt.add(totalTva))
  return {
    lineTotalsHt: lineTotals.map((total) => total.toString()),
    taxes,
    subtotalHt: subtotal.toString(),
    globalDiscountAmount: globalDiscount.toString(),
    totalHt: totalHt.toString(),
    totalTva: totalTva.toString(),
    stampDuty: stamp.toString(),
    totalTtc: totalHt.add(totalTva).add(stamp).toString(),
  }
}

function stampDuty(rule: StampDutyRule, base: Decimal): Decimal {
  switch (rule.kind) {
    case 'none':
      return ZERO_AMOUNT
    case 'fixed':
      return Decimal.of(rule.amount).roundHalfUp(2)
    case 'brackets': {
      if (base.signum() <= 0) return ZERO_AMOUNT
      const bracket = rule.brackets.find(
        (b) =>
          base.compareTo(Decimal.of(b.amountFrom)) >= 0 &&
          (b.amountTo === null || b.amountTo === undefined || base.compareTo(Decimal.of(b.amountTo)) < 0),
      )
      if (bracket === undefined) return ZERO_AMOUNT
      return base.multiply(Decimal.of(bracket.ratePct)).percent().roundHalfUp(2).max(Decimal.of(bracket.minAmount).roundHalfUp(2))
    }
  }
}

/**
 * Spreads `amount` (2 decimals) over `weights` to the cent, the parts always adding up to the amount
 * ("largest remainder", backend Allocation.spread): each part = amount x weight / sum, cut down to the cent; the
 * missing cents go one by one to the largest cut-off remainders (ties: larger weight, then first).
 */
export function spread(amount: Decimal, weights: readonly Decimal[]): Decimal[] {
  if (amount.signum() === 0) return weights.map(() => ZERO_AMOUNT)
  const total = weights.reduce((sum, w) => sum.add(w), Decimal.ZERO)
  if (total.signum() === 0) throw new Error(`cannot spread ${amount.toString()} over weights that are all 0`)
  const parts: Decimal[] = []
  const remainders: Decimal[] = []
  let given = ZERO_AMOUNT
  for (const weight of weights) {
    const exact = amount.multiply(weight).divideDown(total, 10)
    const part = exact.roundDown(2)
    parts.push(part)
    remainders.push(exact.subtract(part))
    given = given.add(part)
  }
  const missingCents = Number(amount.subtract(given).roundHalfUp(2).units)
  const order = weights
    .map((_, i) => i)
    .sort((a, b) => remainders[b].compareTo(remainders[a]) || weights[b].compareTo(weights[a]) || a - b)
  const cent = Decimal.of('0.01')
  for (let k = 0; k < missingCents; k++) {
    const i = order[k % order.length]
    parts[i] = parts[i].add(cent)
  }
  return parts
}
