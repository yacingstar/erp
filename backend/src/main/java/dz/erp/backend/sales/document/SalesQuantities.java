package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quantities that are COMPUTED, never stored: what was brought back of an invoice line by validated credit notes
 * (goods returned). Checked when a credit note is saved (early) and again at validation, under the lock of the
 * invoice (two credit notes can't both use the same remaining quantity).
 */
@Component
@Transactional(readOnly = true)
class SalesQuantities {

	private final JdbcClient jdbc;

	private final SalesDocumentLineRepository lines;

	SalesQuantities(JdbcClient jdbc, SalesDocumentLineRepository lines) {
		this.jdbc = jdbc;
		this.lines = lines;
	}

	/** Base-unit quantity brought back per INVOICE line, by validated credit notes that return goods. */
	Map<Long, BigDecimal> returnedByInvoiceLine(Collection<Long> invoiceLineIds) {
		Map<Long, BigDecimal> result = new HashMap<>();
		if (invoiceLineIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT l.source_line_id, SUM(l.qty_base) AS qty
				  FROM sales_document_line l
				  JOIN sales_document d ON d.company_id = l.company_id AND d.id = l.document_id
				 WHERE l.company_id = :company AND l.source_line_id IN (:lines)
				   AND d.doc_type = 'CREDIT_NOTE' AND d.status = 'VALIDATED' AND d.moves_stock
				 GROUP BY l.source_line_id""")
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(invoiceLineIds))
			.query(rs -> {
				result.put(rs.getLong("source_line_id"), rs.getBigDecimal("qty"));
			});
		return result;
	}

	/** CREDIT_NOTE returning goods: returned (validated) + this one &lt;= invoiced, per invoice line (base unit). */
	void checkReturns(SalesDocument doc, List<SalesDocumentLine> docLines) {
		if (!doc.is(SalesDocument.CREDIT_NOTE) || !doc.isMovesStock()) {
			return;
		}
		Map<Long, BigDecimal> requested = docLines.stream().filter(l -> l.getSourceLineId() != null)
			.collect(Collectors.toMap(SalesDocumentLine::getSourceLineId, SalesDocumentLine::getQtyBase,
					BigDecimal::add, LinkedHashMap::new));
		if (requested.isEmpty()) {
			return;
		}
		Map<Long, SalesDocumentLine> sources = lines.findByCompanyIdAndIdIn(doc.getCompanyId(), requested.keySet())
			.stream().collect(Collectors.toMap(SalesDocumentLine::getId, l -> l));
		Map<Long, BigDecimal> done = returnedByInvoiceLine(requested.keySet());
		requested.forEach((sourceLineId, qty) -> {
			SalesDocumentLine source = Objects.requireNonNull(sources.get(sourceLineId), "source line");
			BigDecimal already = done.getOrDefault(sourceLineId, BigDecimal.ZERO);
			BigDecimal left = source.getQtyBase().subtract(already).max(BigDecimal.ZERO);
			if (qty.compareTo(left) > 0) {
				throw Errors.conflict("RETURN_EXCEEDS_INVOICED",
						"La quantité retournée dépasse la quantité facturée (moins les retours déjà faits).",
						Map.of("sourceLineId", sourceLineId, "productId", source.getProductId(), "invoicedQtyBase",
								source.getQtyBase(), "returnedQtyBase", already, "remainingQtyBase", left,
								"requestedQtyBase", qty));
			}
		});
	}

}
