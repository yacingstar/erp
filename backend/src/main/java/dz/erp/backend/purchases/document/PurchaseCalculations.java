package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import dz.erp.backend.shared.totals.Allocation;
import dz.erp.backend.shared.totals.DocumentTotals;

/**
 * The money side of a purchase document, in one place (pure Java):
 * <ol>
 *   <li>totals with the shared calculator ({@link DocumentTotals}): purchases have no TVA exemption (the supplier's
 *       TVA is always on the bill), and the stamp duty is the amount typed from the supplier's invoice;</li>
 *   <li>landed costs spread over the lines: each cost by its own method, VALUE (in proportion to the line totals HT;
 *       if they are all 0, by quantity) or QUANTITY (in proportion to qty_base), to the cent with
 *       {@link Allocation} so the parts always add up to the cost;</li>
 *   <li>the unit cost per base unit (BLUEPRINT Group 4, to be confirmed by the accountant). The global discount
 *       lowers the cost: it is spread over the lines in proportion to their line totals HT, to the cent
 *       ({@link Allocation}), giving each line's net HT = line total HT - its share. Then
 *       NORMAL = (net HT + landed) / qty_base, IFU = (net HT + round(net HT x rate, 2) + landed) / qty_base,
 *       rounded HALF_UP to 4 decimals.</li>
 * </ol>
 */
final class PurchaseCalculations {

	private PurchaseCalculations() {
	}

	/** Computes and STORES the line totals, landed cost shares and document totals. Returns the calculator result. */
	static DocumentTotals.Result apply(PurchaseDocument doc, List<PurchaseDocumentLine> lines,
			List<PurchaseLandedCost> landedCosts) {
		DocumentTotals.Result result = DocumentTotals.compute(new DocumentTotals.Input(
				lines.stream().map(l -> new DocumentTotals.Line(l.getQuantity(), l.getUnitPriceHt(), l.getDiscountPct(),
						l.getTaxRatePct())).toList(),
				doc.getGlobalDiscountPct(), false, false, false,
				doc.is(PurchaseDocument.INVOICE) ? DocumentTotals.StampDuty.fixed(doc.getStampDuty())
						: DocumentTotals.StampDuty.none()));
		List<BigDecimal> landed = landedShares(lines, result.lineTotalsHt(), landedCosts);
		BigDecimal landedTotal = BigDecimal.ZERO.setScale(2);
		for (int i = 0; i < lines.size(); i++) {
			lines.get(i).amounts(result.lineTotalsHt().get(i), landed.get(i));
		}
		for (PurchaseLandedCost cost : landedCosts) {
			landedTotal = landedTotal.add(cost.getAmountHt());
		}
		doc.totals(result, landedTotal);
		return result;
	}

	static List<BigDecimal> landedShares(List<PurchaseDocumentLine> lines, List<BigDecimal> lineTotals,
			List<PurchaseLandedCost> costs) {
		List<BigDecimal> shares = new ArrayList<>();
		lines.forEach(l -> shares.add(BigDecimal.ZERO.setScale(2)));
		if (lines.isEmpty()) {
			return shares;
		}
		List<BigDecimal> quantities = lines.stream().map(PurchaseDocumentLine::getQtyBase).toList();
		boolean valuesAllZero = lineTotals.stream().allMatch(v -> v.signum() == 0);
		for (PurchaseLandedCost cost : costs) {
			List<BigDecimal> weights = PurchaseLandedCost.QUANTITY.equals(cost.getAllocationMethod()) || valuesAllZero
					? quantities : lineTotals;
			List<BigDecimal> parts = Allocation.spread(cost.getAmountHt(), weights);
			for (int i = 0; i < shares.size(); i++) {
				shares.set(i, shares.get(i).add(parts.get(i)));
			}
		}
		return shares;
	}

	/**
	 * Unit cost per base unit of each line that enters the stock, same order as {@code lines} (after
	 * {@link #apply}, which stored the line totals, the landed cost shares and the global discount amount).
	 */
	static List<BigDecimal> unitCosts(List<PurchaseDocumentLine> lines, BigDecimal globalDiscountAmount,
			String companyTaxRegime) {
		List<BigDecimal> discounts = globalDiscountShares(lines, globalDiscountAmount);
		List<BigDecimal> costs = new ArrayList<>(lines.size());
		for (int i = 0; i < lines.size(); i++) {
			costs.add(unitCost(lines.get(i), discounts.get(i), companyTaxRegime));
		}
		return costs;
	}

	/** The global discount amount spread over the lines in proportion to their line totals HT, to the cent. */
	static List<BigDecimal> globalDiscountShares(List<PurchaseDocumentLine> lines, BigDecimal globalDiscountAmount) {
		List<BigDecimal> totals = lines.stream().map(PurchaseDocumentLine::getLineTotalHt).toList();
		BigDecimal amount = globalDiscountAmount == null ? BigDecimal.ZERO : globalDiscountAmount;
		if (totals.stream().allMatch(v -> v.signum() == 0)) {
			// nothing to spread on (all lines free): the discount is 0 too, since it is a % of the subtotal
			return totals.stream().map(v -> BigDecimal.ZERO.setScale(2)).toList();
		}
		return Allocation.spread(amount, totals);
	}

	/** One line: (net HT [+ TVA of the net HT for an IFU company] + landed cost amount) / qty_base. */
	static BigDecimal unitCost(PurchaseDocumentLine line, BigDecimal globalDiscountShare, String companyTaxRegime) {
		BigDecimal net = line.getLineTotalHt().subtract(globalDiscountShare);
		BigDecimal value = net.add(line.getLandedCostAmount());
		if ("IFU".equals(companyTaxRegime)) {
			value = value.add(DocumentTotals.lineTva(net, line.getTaxRatePct()));
		}
		return value.divide(line.getQtyBase(), 4, RoundingMode.HALF_UP);
	}

}
