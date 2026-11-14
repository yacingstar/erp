package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Quantities that are COMPUTED, never stored (BLUEPRINT Group 4): what was received of an order line, what was sent
 * back of an invoice line, the reception status of an order. Only VALIDATED documents count.
 */
@Component
@Transactional(readOnly = true)
class PurchaseQuantities {

	static final String NOT_RECEIVED = "NOT_RECEIVED";

	static final String PARTIALLY_RECEIVED = "PARTIALLY_RECEIVED";

	static final String FULLY_RECEIVED = "FULLY_RECEIVED";

	private final JdbcClient jdbc;

	PurchaseQuantities(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Base-unit quantity received per ORDER line, by validated receptions. Lines never received are absent. */
	Map<Long, BigDecimal> receivedByOrderLine(Collection<Long> orderLineIds) {
		return sumBySourceLine(orderLineIds, PurchaseDocument.RECEIPT, false);
	}

	/** Base-unit quantity sent back per INVOICE line, by validated credit notes that return goods. */
	Map<Long, BigDecimal> returnedByInvoiceLine(Collection<Long> invoiceLineIds) {
		return sumBySourceLine(invoiceLineIds, PurchaseDocument.CREDIT_NOTE, true);
	}

	private Map<Long, BigDecimal> sumBySourceLine(Collection<Long> sourceLineIds, String docType, boolean movingOnly) {
		Map<Long, BigDecimal> result = new HashMap<>();
		if (sourceLineIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT l.source_line_id, SUM(l.qty_base) AS qty
				  FROM purchase_document_line l
				  JOIN purchase_document d ON d.company_id = l.company_id AND d.id = l.document_id
				 WHERE l.company_id = :company AND l.source_line_id IN (:lines)
				   AND d.doc_type = :type AND d.status = 'VALIDATED' %s
				 GROUP BY l.source_line_id""".formatted(movingOnly ? "AND d.moves_stock" : ""))
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(sourceLineIds))
			.param("type", docType)
			.query(rs -> {
				result.put(rs.getLong("source_line_id"), rs.getBigDecimal("qty"));
			});
		return result;
	}

	/** Reception status of validated ORDERS: nothing received / partly / every line fully received. */
	Map<Long, String> receptionStatus(Collection<Long> orderIds) {
		Map<Long, String> result = new HashMap<>();
		if (orderIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT o.document_id,
				       SUM(COALESCE(r.qty, 0)) AS received,
				       BOOL_AND(COALESCE(r.qty, 0) >= o.qty_base) AS complete
				  FROM purchase_document_line o
				  LEFT JOIN (SELECT l.source_line_id, SUM(l.qty_base) AS qty
				               FROM purchase_document_line l
				               JOIN purchase_document d ON d.company_id = l.company_id AND d.id = l.document_id
				              WHERE l.company_id = :company AND d.doc_type = 'RECEIPT' AND d.status = 'VALIDATED'
				                AND l.source_line_id IS NOT NULL
				              GROUP BY l.source_line_id) r ON r.source_line_id = o.id
				 WHERE o.company_id = :company AND o.document_id IN (:orders)
				 GROUP BY o.document_id""")
			.param("company", CompanyScope.current().companyId())
			.param("orders", List.copyOf(orderIds))
			.query(rs -> {
				String status = rs.getBoolean("complete") ? FULLY_RECEIVED
						: rs.getBigDecimal("received").signum() > 0 ? PARTIALLY_RECEIVED : NOT_RECEIVED;
				result.put(rs.getLong("document_id"), status);
			});
		return result;
	}

}
