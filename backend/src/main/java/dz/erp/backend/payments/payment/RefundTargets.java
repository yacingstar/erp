package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.totals.InvoiceSettlement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a REFUND can be allocated to (prompt 24, BLUEPRINT Group 6 "Refunds"). Money paid back to a customer (payment
 * OUT) or received back from a supplier (payment IN) pays back
 * <ul>
 *   <li>a CREDIT_NOTE of the partner, when the invoice it corrects was paid too much:
 *   <pre>
 *   refundable(credit note) = min(credit note TTC - refunds already on it,
 *                                 over-payment of its invoice - refunds already on ALL credit notes of that invoice)
 *   over-payment(invoice)   = max(0, -(TTC - validated credit notes - allocations of counting payments))
 *   </pre>
 *   (a credit note on an UNPAID invoice only lowers what is owed: nothing to pay back);</li>
 *   <li>an ADVANCE: a counting payment of the partner in the normal direction (IN from a customer, OUT to a supplier)
 *   with an unallocated part: {@code refundable = amount - its allocations - counting refunds already on it}.</li>
 * </ul>
 * Only counting refunds (VALIDATED, not bounced) are taken into account; a draft refund is checked again at its
 * validation. Same {@link PaymentTargets.Target} shape as the invoices: {@code total} = TTC / amount,
 * {@code paid} = what is already used or refunded, {@code remaining()} = what can still be refunded.
 */
@Component
@Transactional
class RefundTargets {

	static final String CREDIT_NOTE = "CREDIT_NOTE";

	static final String ADVANCE = "ADVANCE";

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	private final PaymentAllocations allocations;

	private final JdbcClient jdbc;

	RefundTargets(SalesReceivables receivables, PurchasePayables payables, PaymentAllocations allocations,
			JdbcClient jdbc) {
		this.receivables = receivables;
		this.payables = payables;
		this.allocations = allocations;
		this.jdbc = jdbc;
	}

	/** Every refund target of the partner with something left to refund, oldest first; nothing is locked. */
	@Transactional(readOnly = true)
	List<PaymentTargets.Target> open(boolean customer, long partnerId) {
		List<PaymentTargets.Target> out = new ArrayList<>(creditNotes(customer, partnerId, false));
		out.addAll(advances(customer, partnerId, null));
		return out.stream().filter(t -> t.remaining().signum() > 0).sorted(PaymentTargets.OLDEST_DUE_FIRST).toList();
	}

	/**
	 * Some credit notes / advance payments of the partner, LOCKED until the caller commits (the invoices the credit
	 * notes correct, then the payments, each in id order), with what can be refunded read AFTER the locks. A target
	 * that is not the partner's is absent (the caller answers INVALID_REFERENCE).
	 */
	List<PaymentTargets.Target> lock(boolean customer, long partnerId, Collection<Long> creditNoteIds,
			Collection<Long> paymentIds) {
		List<PaymentTargets.Target> out = new ArrayList<>();
		if (!creditNoteIds.isEmpty()) {
			Set<Long> wanted = Set.copyOf(creditNoteIds);
			creditNotes(customer, partnerId, true).stream().filter(t -> wanted.contains(t.id())).forEach(out::add);
		}
		if (!paymentIds.isEmpty()) {
			jdbc.sql("SELECT id FROM payment WHERE company_id = :company AND id IN (:ids) ORDER BY id FOR UPDATE")
				.param("company", CompanyScope.current().companyId())
				.param("ids", List.copyOf(paymentIds))
				.query(Long.class)
				.list();
			out.addAll(advances(customer, partnerId, paymentIds));
		}
		return out;
	}

	private record Note(long id, String number, String supplierInvoiceNumber, LocalDate date, BigDecimal ttc,
			long invoiceId) {
	}

	/** The partner's validated credit notes with what can still be refunded (locks their invoices if asked). */
	private List<PaymentTargets.Target> creditNotes(boolean customer, long partnerId, boolean lock) {
		List<Note> notes = customer
				? receivables.customerCreditNotes(partnerId).stream()
					.map(c -> new Note(c.id(), c.number(), null, c.docDate(), c.totalTtc(), c.invoiceId()))
					.toList()
				: payables.supplierCreditNotes(partnerId).stream()
					.map(c -> new Note(c.id(), c.number(), c.supplierInvoiceNumber(), c.docDate(), c.totalTtc(),
							c.invoiceId()))
					.toList();
		if (notes.isEmpty()) {
			return List.of();
		}
		Set<Long> invoiceIds = notes.stream().map(Note::invoiceId).collect(Collectors.toSet());
		// the over-payment of each invoice: -(TTC - credit notes - allocations of counting payments), at least 0
		Map<Long, BigDecimal> overPaid = new HashMap<>();
		if (customer) {
			List<SalesReceivables.InvoiceInfo> invoices = lock ? receivables.lockInvoices(invoiceIds)
					: receivables.invoices(invoiceIds);
			Map<Long, BigDecimal> paid = allocations.paidSalesInvoices(invoiceIds);
			invoices.forEach(i -> overPaid.put(i.id(),
					new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id())).remaining().negate()
						.max(BigDecimal.ZERO)));
		}
		else {
			List<PurchasePayables.InvoiceInfo> invoices = lock ? payables.lockInvoices(invoiceIds)
					: payables.invoices(invoiceIds);
			Map<Long, BigDecimal> paid = allocations.paidPurchaseInvoices(invoiceIds);
			invoices.forEach(i -> overPaid.put(i.id(),
					new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id())).remaining().negate()
						.max(BigDecimal.ZERO)));
		}
		List<Long> noteIds = notes.stream().map(Note::id).toList();
		Map<Long, BigDecimal> refunded = customer ? allocations.refundedSalesCreditNotes(noteIds)
				: allocations.refundedPurchaseCreditNotes(noteIds);
		Map<Long, BigDecimal> refundedPerInvoice = new HashMap<>();
		notes.forEach(n -> refundedPerInvoice.merge(n.invoiceId(), refunded.getOrDefault(n.id(), BigDecimal.ZERO),
				BigDecimal::add));
		String column = customer ? "sales_document_id" : "purchase_document_id";
		return notes.stream().map(n -> {
			BigDecimal onNote = n.ttc().subtract(refunded.getOrDefault(n.id(), BigDecimal.ZERO));
			BigDecimal onInvoice = overPaid.getOrDefault(n.invoiceId(), BigDecimal.ZERO)
				.subtract(refundedPerInvoice.getOrDefault(n.invoiceId(), BigDecimal.ZERO));
			BigDecimal refundable = onNote.min(onInvoice).max(BigDecimal.ZERO);
			return new PaymentTargets.Target(CREDIT_NOTE, n.id(), column, partnerId, n.number(),
					n.supplierInvoiceNumber(), n.date(), n.date(), n.ttc(), BigDecimal.ZERO,
					n.ttc().subtract(refundable));
		}).toList();
	}

	/**
	 * Counting payments of the partner in its normal direction (IN from a customer, OUT to a supplier) with their free
	 * part (amount - allocations - counting refunds on them); {@code ids} null = all of the partner's.
	 */
	private List<PaymentTargets.Target> advances(boolean customer, long partnerId, Collection<Long> ids) {
		String partnerColumn = customer ? "customer_id" : "supplier_id";
		record Raw(long id, String number, LocalDate date, BigDecimal amount, BigDecimal allocated) {
		}
		List<Raw> raw = jdbc.sql("""
				SELECT p.id, p.number, p.payment_date, p.amount,
				       COALESCE((SELECT SUM(a.amount) FROM payment_allocation a
				                  WHERE a.company_id = p.company_id AND a.payment_id = p.id), 0) AS allocated
				  FROM payment p
				 WHERE p.company_id = :company AND p.%s = :partner AND p.direction = :direction AND %s
				   AND (CAST(:everything AS boolean) OR p.id IN (:ids))
				 ORDER BY p.payment_date, p.id""".formatted(partnerColumn, PaymentAllocations.COUNTING))
			.param("company", CompanyScope.current().companyId())
			.param("partner", partnerId)
			.param("direction", customer ? Payment.IN : Payment.OUT)
			.param("everything", ids == null)
			.param("ids", ids == null || ids.isEmpty() ? List.of(-1L) : List.copyOf(ids))
			.query((rs, i) -> new Raw(rs.getLong("id"), rs.getString("number"),
					rs.getObject("payment_date", LocalDate.class), rs.getBigDecimal("amount"),
					rs.getBigDecimal("allocated")))
			.list();
		if (raw.isEmpty()) {
			return List.of();
		}
		Map<Long, BigDecimal> refunds = allocations.refundsOfPayments(raw.stream().map(Raw::id).toList());
		return raw.stream()
			.map(r -> new PaymentTargets.Target(ADVANCE, r.id(), "refunded_payment_id", partnerId, r.number(), null,
					r.date(), r.date(), r.amount(), BigDecimal.ZERO,
					r.allocated().add(refunds.getOrDefault(r.id(), BigDecimal.ZERO))))
			.toList();
	}

}
