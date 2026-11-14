package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import dz.erp.backend.shared.totals.Allocation;
import dz.erp.backend.shared.totals.DocumentTotals;

/**
 * The money side of a sales document, in one place (pure Java):
 * <ol>
 *   <li>totals with the shared calculator ({@link DocumentTotals}, BLUEPRINT Group 3): no TVA when the customer is
 *       TVA-exempt or IFU, or our company is IFU; stamp duty only on an INVOICE paid CASH, from the brackets;</li>
 *   <li>the NET HT of each line = line total HT - its share of the global discount (spread in proportion to the line
 *       totals, to the cent, {@link Allocation}) - the base of the below-cost check and of the margin.</li>
 * </ol>
 */
final class SalesCalculations {

	private SalesCalculations() {
	}

	/**
	 * Computes and STORES the line totals and the document totals.
	 *
	 * @param companyIfu our company is under the IFU regime (charges no TVA)
	 * @param brackets   the stamp duty brackets of the document date (only used for an INVOICE paid CASH)
	 */
	static DocumentTotals.Result apply(SalesDocument doc, List<SalesDocumentLine> lines, boolean companyIfu,
			List<DocumentTotals.StampDutyBracket> brackets) {
		DocumentTotals.Result result = DocumentTotals.compute(new DocumentTotals.Input(inputLines(lines),
				doc.getGlobalDiscountPct(), doc.isCustomerTvaExempt(), "IFU".equals(doc.getCustomerTaxRegime()),
				companyIfu, doc.isCashInvoice() ? DocumentTotals.StampDuty.fromBrackets(brackets)
						: DocumentTotals.StampDuty.none()));
		for (int i = 0; i < lines.size(); i++) {
			lines.get(i).lineTotalHt(result.lineTotalsHt().get(i));
		}
		doc.totals(result);
		return result;
	}

	/** TVA per rate of a stored document (for the answer): {@code noTva} as the document was computed. */
	static List<DocumentTotals.TaxLine> taxes(SalesDocument doc, List<SalesDocumentLine> lines, boolean noTva) {
		return DocumentTotals.compute(new DocumentTotals.Input(inputLines(lines), doc.getGlobalDiscountPct(), noTva,
				false, false, DocumentTotals.StampDuty.none())).taxes();
	}

	/** Net HT of each line (after {@link #apply}): line total HT - its share of the global discount amount. */
	static List<BigDecimal> netHt(List<SalesDocumentLine> lines, BigDecimal globalDiscountAmount) {
		List<BigDecimal> totals = lines.stream().map(SalesDocumentLine::getLineTotalHt).toList();
		BigDecimal amount = globalDiscountAmount == null ? BigDecimal.ZERO : globalDiscountAmount;
		if (totals.stream().allMatch(v -> v.signum() == 0)) {
			return totals;
		}
		List<BigDecimal> shares = Allocation.spread(amount, totals);
		return java.util.stream.IntStream.range(0, totals.size())
			.mapToObj(i -> totals.get(i).subtract(shares.get(i)))
			.toList();
	}

	/** Net HT per base unit, 4 decimals (HALF_UP), for messages. */
	static BigDecimal perBaseUnit(BigDecimal netHt, BigDecimal qtyBase) {
		return netHt.divide(qtyBase, 4, RoundingMode.HALF_UP);
	}

	private static List<DocumentTotals.Line> inputLines(List<SalesDocumentLine> lines) {
		return lines.stream()
			.map(l -> new DocumentTotals.Line(l.getQuantity(), l.getUnitPriceHt(), l.getDiscountPct(), l.getTaxRatePct()))
			.toList();
	}

}
