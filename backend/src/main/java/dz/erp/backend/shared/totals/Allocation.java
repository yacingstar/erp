package dz.erp.backend.shared.totals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Spreads an amount over several weights, in cents, so that the parts ALWAYS add up to the amount exactly
 * ("largest remainder" method):
 * <ol>
 *   <li>each part = amount x weight / sum of weights, cut down to the cent;</li>
 *   <li>the cents still missing are given one by one to the parts with the largest cut-off remainder
 *       (ties: the larger weight, then the first one).</li>
 * </ol>
 * Example: 10.00 over the weights 1, 1, 1 → 3.34 + 3.33 + 3.33.
 * <p>
 * Used for the global discount spread over the TVA rates ({@link DocumentTotals}) and for landed costs spread over
 * the lines of a purchase document. Pure Java, no Spring.
 */
public final class Allocation {

	private static final int SCALE = 2;

	private Allocation() {
	}

	/**
	 * @param amount  >= 0, at most 2 decimals
	 * @param weights >= 0 each; their sum must be > 0 unless the amount is 0
	 * @return one part per weight, same order, each >= 0, sum = amount
	 */
	public static List<BigDecimal> spread(BigDecimal amount, List<BigDecimal> weights) {
		if (amount == null || amount.signum() < 0 || amount.stripTrailingZeros().scale() > SCALE) {
			throw new IllegalArgumentException("amount must be >= 0 with at most 2 decimals, got " + amount);
		}
		BigDecimal total = BigDecimal.ZERO;
		for (BigDecimal weight : weights) {
			if (weight == null || weight.signum() < 0) {
				throw new IllegalArgumentException("weights must be >= 0, got " + weight);
			}
			total = total.add(weight);
		}
		List<BigDecimal> parts = new ArrayList<>(weights.size());
		if (amount.signum() == 0) {
			weights.forEach(w -> parts.add(BigDecimal.ZERO.setScale(SCALE)));
			return parts;
		}
		if (total.signum() == 0) {
			throw new IllegalArgumentException("cannot spread " + amount + " over weights that are all 0");
		}

		// 1. exact share, cut down to the cent; remember what was cut off
		List<BigDecimal> remainders = new ArrayList<>(weights.size());
		BigDecimal given = BigDecimal.ZERO;
		for (BigDecimal weight : weights) {
			BigDecimal exact = amount.multiply(weight).divide(total, 10, RoundingMode.DOWN);
			BigDecimal part = exact.setScale(SCALE, RoundingMode.DOWN);
			parts.add(part);
			remainders.add(exact.subtract(part));
			given = given.add(part);
		}

		// 2. the missing cents go to the largest remainders
		int missingCents = amount.subtract(given).movePointRight(SCALE).intValueExact();
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < weights.size(); i++) {
			order.add(i);
		}
		order.sort(Comparator.<Integer, BigDecimal>comparing(remainders::get).reversed()
			.thenComparing(Comparator.<Integer, BigDecimal>comparing(weights::get).reversed())
			.thenComparing(Comparator.naturalOrder()));
		BigDecimal cent = BigDecimal.ONE.movePointLeft(SCALE);
		for (int k = 0; k < missingCents; k++) {
			int i = order.get(k % order.size());
			parts.set(i, parts.get(i).add(cent));
		}
		return parts;
	}

}
