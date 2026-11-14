package dz.erp.backend.sales;

import java.math.BigDecimal;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The SALES part of a customer's balance (public API of the sales module): validated invoices, validated credit
 * notes, and the validated deliveries not invoiced yet. The payments part comes from {@link CustomerPaymentParts}.
 * Used by the credit-limit check today; the customer statement (payments module, phase F) will use the same numbers.
 * Amounts are the documents' TTC; a credit note's TTC is stored positive and LOWERS the balance.
 */
@Service
@Transactional(readOnly = true)
public class SalesReceivables {

	/**
	 * @param invoices       sum of the TTC of the customer's VALIDATED invoices
	 * @param creditNotes    sum of the TTC of the customer's VALIDATED credit notes
	 * @param openDeliveries sum of the TTC of the customer's VALIDATED deliveries that are not on a VALIDATED invoice
	 *                       yet (goods gone, not billed: a debt to come)
	 */
	public record Parts(BigDecimal invoices, BigDecimal creditNotes, BigDecimal openDeliveries) {

		/** invoices - credit notes: what the customer owes for documents, before payments and opening balance. */
		public BigDecimal invoicedNet() {
			return invoices.subtract(creditNotes);
		}

	}

	private final JdbcClient jdbc;

	SalesReceivables(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * @param excludedInvoiceId an invoice being validated (or null): the deliveries it bills are not "open" any more
	 *                          (its own TTC replaces theirs), so they are left out of {@code openDeliveries}
	 */
	public Parts customerParts(long customerId, Long excludedInvoiceId) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(CASE WHEN d.doc_type = 'INVOICE' THEN d.total_ttc END), 0) AS invoices,
				       COALESCE(SUM(CASE WHEN d.doc_type = 'CREDIT_NOTE' THEN d.total_ttc END), 0) AS credit_notes,
				       COALESCE(SUM(CASE WHEN d.doc_type = 'DELIVERY' AND NOT EXISTS (
				                    SELECT 1 FROM sales_invoice_delivery l
				                      JOIN sales_document i ON i.company_id = l.company_id AND i.id = l.invoice_id
				                     WHERE l.company_id = d.company_id AND l.delivery_id = d.id
				                       AND (i.status = 'VALIDATED' OR i.id = CAST(:excluded AS bigint)))
				                THEN d.total_ttc END), 0) AS open_deliveries
				  FROM sales_document d
				 WHERE d.company_id = :company AND d.customer_id = :customer AND d.status = 'VALIDATED'
				   AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE', 'DELIVERY')""")
			.param("company", CompanyScope.current().companyId())
			.param("customer", customerId)
			.param("excluded", excludedInvoiceId)
			.query((rs, i) -> new Parts(rs.getBigDecimal("invoices"), rs.getBigDecimal("credit_notes"),
					rs.getBigDecimal("open_deliveries")))
			.single();
	}

}
