package dz.erp.backend.purchases;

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
 * The PURCHASES part of what we owe a supplier (public API of the purchases module, the mirror of
 * {@code sales.SalesReceivables}): validated supplier invoices and credit notes. The payments module adds the opening
 * balance and the payments OUT (BLUEPRINT Group 6 "supplier balance"), allocates payments to these invoices and
 * prints the supplier statement and the aging from them. Amounts are TTC; a credit note's TTC is stored positive and
 * LOWERS what we owe.
 */
@Service
@Transactional(readOnly = true)
public class PurchasePayables {

	/** @param invoices / creditNotes sums of the TTC of the supplier's VALIDATED invoices / credit notes */
	public record Parts(BigDecimal invoices, BigDecimal creditNotes) {
	}

	/**
	 * A VALIDATED supplier invoice.
	 *
	 * @param number                our legal number (FF-...)
	 * @param supplierInvoiceNumber the supplier's own number, as on its bill
	 * @param dueDate               the due date, or the invoice date when it has none
	 * @param creditedTtc           TTC of its VALIDATED credit notes, 0 if none
	 */
	public record InvoiceInfo(long id, long supplierId, String number, String supplierInvoiceNumber,
			LocalDate docDate, LocalDate dueDate, BigDecimal totalTtc, BigDecimal creditedTtc, String currency) {
	}

	/** A VALIDATED invoice or credit note of the supplier (the purchase lines of a supplier statement). */
	public record StatementDocument(long id, String docType, String number, String supplierInvoiceNumber,
			LocalDate docDate, LocalDate dueDate, BigDecimal totalTtc, String sourceNumber) {
	}

	private static final String INVOICE_SELECT = """
			SELECT d.id, d.supplier_id, d.number, d.supplier_invoice_number, d.doc_date,
			       COALESCE(d.due_date, d.doc_date) AS due_date, d.total_ttc, d.currency,
			       COALESCE((SELECT SUM(c.total_ttc) FROM purchase_document c
			                  WHERE c.company_id = d.company_id AND c.source_document_id = d.id
			                    AND c.doc_type = 'CREDIT_NOTE' AND c.status = 'VALIDATED'), 0) AS credited
			  FROM purchase_document d
			 WHERE d.company_id = :company AND d.doc_type = 'INVOICE' AND d.status = 'VALIDATED'""";

	private final JdbcClient jdbc;

	PurchasePayables(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Parts supplierParts(long supplierId) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(CASE WHEN doc_type = 'INVOICE' THEN total_ttc END), 0) AS invoices,
				       COALESCE(SUM(CASE WHEN doc_type = 'CREDIT_NOTE' THEN total_ttc END), 0) AS credit_notes
				  FROM purchase_document
				 WHERE company_id = :company AND supplier_id = :supplier AND status = 'VALIDATED'
				   AND doc_type IN ('INVOICE', 'CREDIT_NOTE')""")
			.param("company", CompanyScope.current().companyId())
			.param("supplier", supplierId)
			.query((rs, i) -> new Parts(rs.getBigDecimal("invoices"), rs.getBigDecimal("credit_notes")))
			.single();
	}

	/** The VALIDATED supplier invoices of the current company among {@code ids} (others absent). */
	public List<InvoiceInfo> invoices(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(INVOICE_SELECT + " AND d.id IN (:ids) ORDER BY d.id")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(PurchasePayables::invoice)
			.list();
	}

	/** Same as {@link #invoices}, with the invoice rows LOCKED (FOR UPDATE, in id order) until the caller commits. */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<InvoiceInfo> lockInvoices(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		jdbc.sql("""
				SELECT id FROM purchase_document
				 WHERE company_id = :company AND id IN (:ids) AND doc_type = 'INVOICE'
				 ORDER BY id FOR UPDATE""")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(Long.class)
			.list();
		return invoices(ids);
	}

	/** The VALIDATED invoices of one supplier ({@code supplierId} null = every supplier), oldest due date first. */
	public List<InvoiceInfo> supplierInvoices(Long supplierId) {
		return jdbc.sql(INVOICE_SELECT + " " + """
				 AND (CAST(:supplier AS bigint) IS NULL OR d.supplier_id = CAST(:supplier AS bigint))
				 ORDER BY due_date, d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("supplier", supplierId)
			.query(PurchasePayables::invoice)
			.list();
	}

	/** The supplier's VALIDATED invoices and credit notes, by date then id. */
	public List<StatementDocument> statementDocuments(long supplierId) {
		return jdbc.sql("""
				SELECT d.id, d.doc_type, d.number, d.supplier_invoice_number, d.doc_date, d.due_date, d.total_ttc,
				       s.number AS source_number
				  FROM purchase_document d
				  LEFT JOIN purchase_document s ON s.company_id = d.company_id AND s.id = d.source_document_id
				 WHERE d.company_id = :company AND d.supplier_id = :supplier AND d.status = 'VALIDATED'
				   AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
				 ORDER BY d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("supplier", supplierId)
			.query((rs, i) -> new StatementDocument(rs.getLong("id"), rs.getString("doc_type"), rs.getString("number"),
					rs.getString("supplier_invoice_number"), rs.getObject("doc_date", LocalDate.class),
					rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("total_ttc"),
					"CREDIT_NOTE".equals(rs.getString("doc_type")) ? rs.getString("source_number") : null))
			.list();
	}

	/** A VALIDATED supplier credit note and the invoice it corrects (supplier refunds, prompt 24). */
	public record CreditNoteInfo(long id, long supplierId, String number, String supplierInvoiceNumber,
			LocalDate docDate, BigDecimal totalTtc, long invoiceId) {
	}

	/** The VALIDATED credit notes of one supplier ({@code supplierId} null = every supplier), by date then id. */
	public List<CreditNoteInfo> supplierCreditNotes(Long supplierId) {
		return jdbc.sql("""
				SELECT d.id, d.supplier_id, d.number, d.supplier_invoice_number, d.doc_date, d.total_ttc,
				       d.source_document_id
				  FROM purchase_document d
				 WHERE d.company_id = :company AND d.doc_type = 'CREDIT_NOTE' AND d.status = 'VALIDATED'
				   AND (CAST(:supplier AS bigint) IS NULL OR d.supplier_id = CAST(:supplier AS bigint))
				 ORDER BY d.doc_date, d.id""")
			.param("company", CompanyScope.current().companyId())
			.param("supplier", supplierId)
			.query((rs, i) -> new CreditNoteInfo(rs.getLong("id"), rs.getLong("supplier_id"), rs.getString("number"),
					rs.getString("supplier_invoice_number"), rs.getObject("doc_date", LocalDate.class),
					rs.getBigDecimal("total_ttc"), rs.getLong("source_document_id")))
			.list();
	}

	private static InvoiceInfo invoice(ResultSet rs, int row) throws SQLException {
		return new InvoiceInfo(rs.getLong("id"), rs.getLong("supplier_id"), rs.getString("number"),
				rs.getString("supplier_invoice_number"), rs.getObject("doc_date", LocalDate.class),
				rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("total_ttc"), rs.getBigDecimal("credited"),
				rs.getString("currency"));
	}

}
