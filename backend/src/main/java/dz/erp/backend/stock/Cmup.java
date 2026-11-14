package dz.erp.backend.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The weighted average cost formulas (BLUEPRINT Group 5, to be confirmed by the accountant). Pure arithmetic: the
 * caller reads the stock and the CMUP under the product lock. Results have 4 decimals (NUMERIC(18,4)), HALF_UP.
 */
final class Cmup {

	static final int SCALE = 4;

	private Cmup() {
	}

	/**
	 * After an IN move:
	 * <pre>
	 * new CMUP = (stock before x old CMUP + qty in x unit cost) / (stock before + qty in)
	 * if stock before <= 0: new CMUP = unit cost
	 * </pre>
	 *
	 * @param stockBefore quantity of the product in ALL depots of the company, before the move
	 */
	static BigDecimal afterIn(BigDecimal stockBefore, BigDecimal cmup, BigDecimal qtyIn, BigDecimal unitCost) {
		if (stockBefore.signum() <= 0) {
			return unitCost.setScale(SCALE, RoundingMode.HALF_UP);
		}
		BigDecimal value = stockBefore.multiply(cmup).add(qtyIn.multiply(unitCost));
		return value.divide(stockBefore.add(qtyIn), SCALE, RoundingMode.HALF_UP);
	}

	/**
	 * After the cancellation (reversal) of an IN move: the IN is taken out of the average again.
	 * <pre>
	 * new CMUP = (stock x CMUP - qty x cost) / (stock - qty)   when stock - qty > 0
	 * otherwise the current CMUP is kept
	 * </pre>
	 * Also kept when the formula would give a negative cost (possible when part of the goods already left at a
	 * lower average): a cost can't be negative (product.cost_price >= 0).
	 *
	 * @param stock quantity in ALL depots of the company, before the reversal (the goods are still counted)
	 * @param qty   the quantity of the cancelled IN move (> 0)
	 * @param cost  the unit cost of the cancelled IN move
	 */
	static BigDecimal afterCancelledIn(BigDecimal stock, BigDecimal cmup, BigDecimal qty, BigDecimal cost) {
		BigDecimal rest = stock.subtract(qty);
		if (rest.signum() <= 0) {
			return cmup;
		}
		BigDecimal value = stock.multiply(cmup).subtract(qty.multiply(cost)).divide(rest, SCALE, RoundingMode.HALF_UP);
		return value.signum() < 0 ? cmup : value;
	}

}
