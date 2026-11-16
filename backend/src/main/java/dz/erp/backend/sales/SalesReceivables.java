package dz.erp.backend.sales;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The SALES part of a customer's balance (public API of the sales module): validated invoices, validated credit
 * notes, and the validated deliveries not invoiced yet. The payments part comes from {@link CustomerPaymentParts}.
 * Used by the credit-limit check, and by the payments module (allocations, invoice remaining, statement, aging) — the
 * same queries, so the limit check and the statement can never disagree.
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

	/**
	 * A VALIDATED sales invoice, as the payments module needs it.
	 *
	 * @param dueDate     the due date, or the invoice date when the invoice has none
	 * @param creditedTtc TTC of its VALIDATED credit notes (both kinds), 0 if none
	 */
	public record InvoiceInfo(long id, long customerId, String number, LocalDate docDate, LocalDate dueDate,
			BigDecimal totalTtc, BigDecimal creditedTtc, boolean counterSale, String currency) {
	}

	/**
	 * One line of a customer statement coming from sales: a VALIDATED invoice (debit) or credit note (credit).
	 *
	 * @param docType       INVOICE or CREDIT_NOTE
	 * @param sourceNumber  a credit note: the number of the invoice it corrects (else null)
	 */
	public record StatementDocument(long id, String docType, String number, LocalDate docDate, LocalDate dueDate,
			BigDecimal totalTtc, String sourceNumber) {
	}

	private static final String INVOICE_SELECT = """
			SELECT d.id, d.customer_id, d.number, d.doc_date, COALESCE(d.due_date, d.doc_date) AS due_date,
			       d.total_ttc, d.is_counter_sale, d.currency,
			       COALESCE((SELECT SUM(c.total_ttc) FROM sales_document c
			                  WHERE c.company_id = d.company_id AND c.source_document_id = d.id
			                    AND c.doc_type = 'CREDIT_NOTE' AND c.status = 'VALIDATED'), 0) AS credited
			  FROM sales_document d
			 WHERE d.company_id = :company AND d.doc_type = 'INVOICE' AND d.status = 'VALIDATED'""";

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

	/** The VALIDATED invoices of the current company among {@code ids} (anything else is simply absent). */
	public List<InvoiceInfo> invoices(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(INVOICE_SELECT + " AND d.id IN (:ids) ORDER BY d.id")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(SalesReceivables::invoice)
			.list();
	}

	/**
	 * Same as {@link #invoices}, but the invoice rows are LOCKED ({@code SELECT ... FOR UPDATE}, in id order so two
	 * transactions never wait for each other in a circle) until the caller's transaction ends. The payments module
	 * takes this lock before checking "allocation <= invoice remaining": a second payment (or a credit note being
	 * validated, which locks its invoice too) waits, then sees the first one's rows.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<InvoiceInfo> lockInvoices(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		jdbc.sql("""
				SELECT id FROM sales_document
				 WHERE company_id = :company AND id IN (:ids) AND doc_type = 'INVOICE'
				 ORDER BY id FOR UPDATE""")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(Long.class)
			.list();
		return invoices(ids);
	}

	/** The VALIDATED invoices of one customer ({@code customerId} null = every customer), oldest due date first. */
	public List<InvoiceInfo> customerInvoices(Long customerId) {
		return jdbc.sql(INVOICE_SELECT + " " + """
				 AND (CAST(:customer AS bigint) IS NULL OR d.customer_id = CAST(:customer AS bigint))
				 ORDER BY due_date, d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("customer", customerId)
			.query(SalesReceivables::invoice)
			.list();
	}

	/** The customer's VALIDATED invoices and credit notes, by date then id (the sales lines of a statement). */
	public List<StatementDocument> statementDocuments(long customerId) {
		return jdbc.sql("""
				SELECT d.id, d.doc_type, d.number, d.doc_date, d.due_date, d.total_ttc, s.number AS source_number
				  FROM sales_document d
				  LEFT JOIN sales_document s ON s.company_id = d.company_id AND s.id = d.source_document_id
				 WHERE d.company_id = :company AND d.customer_id = :customer AND d.status = 'VALIDATED'
				   AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
				 ORDER BY d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("customer", customerId)
			.query((rs, i) -> new StatementDocument(rs.getLong("id"), rs.getString("doc_type"), rs.getString("number"),
					rs.getObject("doc_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
					rs.getBigDecimal("total_ttc"),
					"CREDIT_NOTE".equals(rs.getString("doc_type")) ? rs.getString("source_number") : null))
			.list();
	}

	/**
	 * A VALIDATED credit note and the invoice it corrects (refunds, prompt 24: the money of a credit note on an
	 * invoice already paid can be paid back to the customer).
	 */
	public record CreditNoteInfo(long id, long customerId, String number, LocalDate docDate, BigDecimal totalTtc,
			long invoiceId) {
	}

	/** The VALIDATED credit notes of one customer ({@code customerId} null = every customer), by date then id. */
	public List<CreditNoteInfo> customerCreditNotes(Long customerId) {
		return jdbc.sql("""
				SELECT d.id, d.customer_id, d.number, d.doc_date, d.total_ttc, d.source_document_id
				  FROM sales_document d
				 WHERE d.company_id = :company AND d.doc_type = 'CREDIT_NOTE' AND d.status = 'VALIDATED'
				   AND (CAST(:customer AS bigint) IS NULL OR d.customer_id = CAST(:customer AS bigint))
				 ORDER BY d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("customer", customerId)
			.query((rs, i) -> new CreditNoteInfo(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("number"),
					rs.getObject("doc_date", LocalDate.class), rs.getBigDecimal("total_ttc"),
					rs.getLong("source_document_id")))
			.list();
	}

	private static InvoiceInfo invoice(ResultSet rs, int row) throws SQLException {
		return new InvoiceInfo(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("number"),
				rs.getObject("doc_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
				rs.getBigDecimal("total_ttc"), rs.getBigDecimal("credited"), rs.getBoolean("is_counter_sale"),
				rs.getString("currency"));
	}

}
