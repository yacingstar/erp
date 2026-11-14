package dz.erp.backend.shared.totals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The totals of a sales or purchase document, exactly as written in BLUEPRINT Group 3 ("Totals calculation
 * rules", to be confirmed by the accountant). Pure Java (BigDecimal, no Spring), so it is easy to test and the same
 * code serves sales and purchases.
 * <pre>
 * line total HT  = round(qty x unit price HT x (1 - line discount %), 2)
 * subtotal HT    = sum of the line totals
 * global discount = round(subtotal x global %, 2);   total HT = subtotal - global discount
 * TVA per rate   = round(HT base of that rate after global discount x rate, 2), summed
 *                  (0 when the customer is TVA-exempt or IFU, or the company is IFU)
 * stamp duty     = only when asked (sales INVOICE paid CASH: brackets; purchases: the amount typed from the bill)
 * total TTC      = total HT + TVA + stamp duty
 * </pre>
 * Precisions chosen where the BLUEPRINT is silent (written in BLUEPRINT Group 3 too):
 * <ul>
 *   <li>"HT base of a rate after global discount" = the line totals of that rate minus their share of the global
 *       discount; the discount is spread over the rates in proportion to their line totals with {@link Allocation}
 *       (to the cent, the bases always add up to total HT exactly);</li>
 *   <li>rounding is HALF_UP to 2 decimals, only at the points above (no rounding in between);</li>
 *   <li>stamp duty from brackets: base = total HT + TVA; the bracket with {@code from <= base < to} (no {@code to}
 *       = no upper limit); duty = max(round(base x rate %, 2), minimum of the bracket); 0 if no bracket matches or the
 *       base is 0.</li>
 * </ul>
 */
public final class DocumentTotals {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private DocumentTotals() {
	}

	// ---------- input ----------

	/**
	 * One document line.
	 *
	 * @param quantity    >= 0, in the line's unit (packaging or base unit)
	 * @param unitPriceHt >= 0, per that unit
	 * @param discountPct 0..100 (null = 0)
	 * @param taxRatePct  0..100, e.g. 19.00
	 */
	public record Line(BigDecimal quantity, BigDecimal unitPriceHt, BigDecimal discountPct, BigDecimal taxRatePct) {

		public Line {
			requireNonNegative(quantity, "quantity");
			requireNonNegative(unitPriceHt, "unitPriceHt");
			discountPct = discountPct == null ? BigDecimal.ZERO : discountPct;
			requirePercent(discountPct, "discountPct");
			requirePercent(taxRatePct, "taxRatePct");
		}

	}

	/** A stamp duty bracket: {@code from} included, {@code to} excluded (null = no upper limit). */
	public record StampDutyBracket(BigDecimal amountFrom, BigDecimal amountTo, BigDecimal ratePct,
			BigDecimal minAmount) {

		public StampDutyBracket {
			requireNonNegative(amountFrom, "amountFrom");
			requirePercent(ratePct, "ratePct");
			minAmount = minAmount == null ? BigDecimal.ZERO : minAmount;
			requireNonNegative(minAmount, "minAmount");
			if (amountTo != null && amountTo.compareTo(amountFrom) <= 0) {
				throw new IllegalArgumentException("amountTo must be > amountFrom");
			}
		}

		boolean contains(BigDecimal amount) {
			return amount.compareTo(amountFrom) >= 0 && (amountTo == null || amount.compareTo(amountTo) < 0);
		}

	}

	/** How the stamp duty is obtained: none, a typed amount (purchases), or computed from brackets (sales). */
	public sealed interface StampDuty {

		StampDuty NONE = new None();

		static StampDuty none() {
			return NONE;
		}

		/** The amount printed on the supplier's invoice (purchases): taken as is. */
		static StampDuty fixed(BigDecimal amount) {
			return new Fixed(amount);
		}

		/** Sales INVOICE paid CASH: computed from the brackets valid at the document date. */
		static StampDuty fromBrackets(List<StampDutyBracket> brackets) {
			return new FromBrackets(brackets);
		}

		record None() implements StampDuty {
		}

		record Fixed(BigDecimal amount) implements StampDuty {

			public Fixed {
				requireNonNegative(amount, "stamp duty");
				if (amount.stripTrailingZeros().scale() > 2) {
					throw new IllegalArgumentException("stamp duty has at most 2 decimals");
				}
			}

		}

		record FromBrackets(List<StampDutyBracket> brackets) implements StampDuty {

			public FromBrackets {
				brackets = List.copyOf(brackets);
			}

		}

	}

	/**
	 * @param globalDiscountPct  0..100 (null = 0)
	 * @param customerTvaExempt  sales: the customer is exempt from TVA
	 * @param customerIfu        sales: the customer is under the IFU regime
	 * @param companyIfu         sales: our company is under the IFU regime (it charges no TVA). Purchases pass
	 *                           false for all three: the supplier's TVA is always on its bill
	 */
	public record Input(List<Line> lines, BigDecimal globalDiscountPct, boolean customerTvaExempt,
			boolean customerIfu, boolean companyIfu, StampDuty stampDuty) {

		public Input {
			lines = List.copyOf(lines);
			globalDiscountPct = globalDiscountPct == null ? BigDecimal.ZERO : globalDiscountPct;
			requirePercent(globalDiscountPct, "globalDiscountPct");
			stampDuty = stampDuty == null ? StampDuty.NONE : stampDuty;
		}

		/** A document without any TVA exemption and without stamp duty (e.g. a purchase order). */
		public static Input of(List<Line> lines, BigDecimal globalDiscountPct) {
			return new Input(lines, globalDiscountPct, false, false, false, StampDuty.NONE);
		}

		boolean noTva() {
			return customerTvaExempt || customerIfu || companyIfu;
		}

	}

	// ---------- output ----------

	/** TVA of one rate: its HT base after the global discount, and the TVA. */
	public record TaxLine(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	/**
	 * @param lineTotalsHt one per input line, same order
	 * @param taxes        one per distinct rate, by rate ascending
	 */
	public record Result(List<BigDecimal> lineTotalsHt, List<TaxLine> taxes, BigDecimal subtotalHt,
			BigDecimal globalDiscountAmount, BigDecimal totalHt, BigDecimal totalTva, BigDecimal stampDuty,
			BigDecimal totalTtc) {
	}

	// ---------- the calculation ----------

	public static Result compute(Input input) {
		// line totals and subtotal
		List<BigDecimal> lineTotals = new ArrayList<>(input.lines().size());
		Map<BigDecimal, BigDecimal> sumByRate = new TreeMap<>();          // rate (scale 2) -> line totals
		BigDecimal subtotal = amount(BigDecimal.ZERO);
		for (Line line : input.lines()) {
			BigDecimal total = lineTotalHt(line.quantity(), line.unitPriceHt(), line.discountPct());
			lineTotals.add(total);
			subtotal = subtotal.add(total);
			sumByRate.merge(line.taxRatePct().setScale(2, RoundingMode.UNNECESSARY), total, BigDecimal::add);
		}

		// global discount
		BigDecimal globalDiscount = round2(subtotal.multiply(input.globalDiscountPct()).divide(HUNDRED));
		BigDecimal totalHt = subtotal.subtract(globalDiscount);

		// TVA per rate, on the base after the global discount
		List<BigDecimal> rates = new ArrayList<>(sumByRate.keySet());
		List<BigDecimal> sums = rates.stream().map(sumByRate::get).toList();
		List<BigDecimal> discountShares = Allocation.spread(globalDiscount, sums);
		List<TaxLine> taxes = new ArrayList<>(rates.size());
		BigDecimal totalTva = amount(BigDecimal.ZERO);
		for (int i = 0; i < rates.size(); i++) {
			BigDecimal base = sums.get(i).subtract(discountShares.get(i));
			BigDecimal tva = input.noTva() ? amount(BigDecimal.ZERO) : round2(base.multiply(rates.get(i)).divide(HUNDRED));
			taxes.add(new TaxLine(rates.get(i), base, tva));
			totalTva = totalTva.add(tva);
		}

		// stamp duty and TTC
		BigDecimal stampDuty = stampDuty(input.stampDuty(), totalHt.add(totalTva));
		BigDecimal totalTtc = totalHt.add(totalTva).add(stampDuty);
		return new Result(List.copyOf(lineTotals), List.copyOf(taxes), subtotal, globalDiscount, totalHt, totalTva,
				stampDuty, totalTtc);
	}

	/** round(qty x unit price HT x (1 - discount %), 2). */
	public static BigDecimal lineTotalHt(BigDecimal quantity, BigDecimal unitPriceHt, BigDecimal discountPct) {
		BigDecimal discount = discountPct == null ? BigDecimal.ZERO : discountPct;
		return round2(quantity.multiply(unitPriceHt).multiply(HUNDRED.subtract(discount)).divide(HUNDRED));
	}

	/**
	 * The TVA of ONE line: round(line total HT x rate, 2). Not part of the document totals (TVA is computed per
	 * rate); used by the purchase unit cost of an IFU company, where TVA is a cost (BLUEPRINT Group 4).
	 */
	public static BigDecimal lineTva(BigDecimal lineTotalHt, BigDecimal taxRatePct) {
		return round2(lineTotalHt.multiply(taxRatePct).divide(HUNDRED));
	}

	static BigDecimal stampDuty(StampDuty rule, BigDecimal base) {
		return switch (rule) {
			case StampDuty.None none -> amount(BigDecimal.ZERO);
			case StampDuty.Fixed fixed -> amount(fixed.amount());
			case StampDuty.FromBrackets brackets -> {
				if (base.signum() <= 0) {
					yield amount(BigDecimal.ZERO);
				}
				yield brackets.brackets().stream()
					.filter(b -> b.contains(base))
					.findFirst()
					.map(b -> round2(base.multiply(b.ratePct()).divide(HUNDRED)).max(amount(b.minAmount())))
					.orElse(amount(BigDecimal.ZERO));
			}
		};
	}

	private static BigDecimal round2(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	private static BigDecimal amount(BigDecimal value) {
		return value.setScale(2, RoundingMode.UNNECESSARY);
	}

	private static void requireNonNegative(BigDecimal value, String name) {
		if (value == null || value.signum() < 0) {
			throw new IllegalArgumentException(name + " must be >= 0, got " + value);
		}
	}

	private static void requirePercent(BigDecimal value, String name) {
		if (value == null || value.signum() < 0 || value.compareTo(HUNDRED) > 0) {
			throw new IllegalArgumentException(name + " must be between 0 and 100, got " + value);
		}
	}

}
