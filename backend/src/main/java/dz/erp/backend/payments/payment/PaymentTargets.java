package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dz.erp.backend.payments.opening.OpeningBalances;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.totals.InvoiceSettlement;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a payment can be allocated to (BLUEPRINT Group 6): the partner's VALIDATED invoices (sales invoices for a
 * customer, supplier invoices for a supplier, read through the sales / purchases public APIs) and its opening
 * balance, each with what remains to pay:
 * <pre>
 * invoice         remaining = TTC - validated credit notes - allocations of counting payments
 * opening balance remaining = amount - allocations of counting payments
 * </pre>
 * "Oldest due first" order (auto-allocate, open items): due date (an opening balance's = its balance date, so it comes
 * first), then document date, then the opening balance before invoices, then id.
 */
@Component
@Transactional
class PaymentTargets {

	static final String INVOICE = "INVOICE";

	static final String OPENING_BALANCE = "OPENING_BALANCE";

	/**
	 * One target and what remains of it.
	 *
	 * @param column the payment_allocation column of this target
	 */
	record Target(String type, long id, String column, long partnerId, String number, String supplierInvoiceNumber,
			LocalDate docDate, LocalDate dueDate, BigDecimal total, BigDecimal credited, BigDecimal paid) {

		BigDecimal remaining() {
			return new InvoiceSettlement(total, credited, paid).remaining();
		}

		boolean isOpening() {
			return OPENING_BALANCE.equals(type);
		}

	}

	static final Comparator<Target> OLDEST_DUE_FIRST = Comparator.comparing(Target::dueDate)
		.thenComparing(Target::docDate)
		.thenComparing(t -> t.isOpening() ? 0 : 1)
		.thenComparingLong(Target::id);

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	private final OpeningBalances openingBalances;

	private final PaymentAllocations allocations;

	PaymentTargets(SalesReceivables receivables, PurchasePayables payables, OpeningBalances openingBalances,
			PaymentAllocations allocations) {
		this.receivables = receivables;
		this.payables = payables;
		this.openingBalances = openingBalances;
		this.allocations = allocations;
	}

	/** Every target of the partner (also fully paid ones), oldest due first; nothing is locked. */
	@Transactional(readOnly = true)
	List<Target> all(boolean in, long partnerId) {
		List<Target> out = new ArrayList<>();
		if (in) {
			List<SalesReceivables.InvoiceInfo> invoices = receivables.customerInvoices(partnerId);
			out.addAll(sales(invoices));
			openingBalances.ofCustomer(partnerId).ifPresent(o -> out.add(opening(o, partnerId)));
		}
		else {
			List<PurchasePayables.InvoiceInfo> invoices = payables.supplierInvoices(partnerId);
			out.addAll(purchases(invoices));
			openingBalances.ofSupplier(partnerId).ifPresent(o -> out.add(opening(o, partnerId)));
		}
		out.sort(OLDEST_DUE_FIRST);
		return out;
	}

	/** The partner's targets that still have something to pay (remaining > 0), oldest due first. */
	@Transactional(readOnly = true)
	List<Target> open(boolean in, long partnerId) {
		return all(in, partnerId).stream().filter(t -> t.remaining().signum() > 0).toList();
	}

	/**
	 * These invoices and this opening balance, LOCKED until the caller commits (invoices in id order, then the opening
	 * balance), with their remaining read AFTER the lock. A target that is not a validated invoice / opening balance
	 * of the current company is absent; the caller checks the partner.
	 */
	List<Target> lock(boolean in, Collection<Long> invoiceIds, Long openingBalanceId) {
		List<Target> out = new ArrayList<>();
		if (in) {
			out.addAll(sales(receivables.lockInvoices(invoiceIds)));
		}
		else {
			out.addAll(purchases(payables.lockInvoices(invoiceIds)));
		}
		if (openingBalanceId != null) {
			Optional<OpeningBalances.Info> o = openingBalances.lock(openingBalanceId)
				.filter(info -> in ? info.customerId() != null : info.supplierId() != null);   // a customer's for IN
			o.ifPresent(info -> out.add(opening(info, in ? info.customerId() : info.supplierId())));
		}
		return out;
	}

	private List<Target> sales(List<SalesReceivables.InvoiceInfo> invoices) {
		Map<Long, BigDecimal> paid = allocations.paidSalesInvoices(invoices.stream().map(SalesReceivables.InvoiceInfo::id).toList());
		return invoices.stream()
			.map(i -> new Target(INVOICE, i.id(), "sales_document_id", i.customerId(), i.number(), null, i.docDate(),
					i.dueDate(), i.totalTtc(), i.creditedTtc(), paid.getOrDefault(i.id(), BigDecimal.ZERO)))
			.toList();
	}

	private List<Target> purchases(List<PurchasePayables.InvoiceInfo> invoices) {
		Map<Long, BigDecimal> paid = allocations.paidPurchaseInvoices(invoices.stream().map(PurchasePayables.InvoiceInfo::id).toList());
		return invoices.stream()
			.map(i -> new Target(INVOICE, i.id(), "purchase_document_id", i.supplierId(), i.number(),
					i.supplierInvoiceNumber(), i.docDate(), i.dueDate(), i.totalTtc(), i.creditedTtc(),
					paid.getOrDefault(i.id(), BigDecimal.ZERO)))
			.toList();
	}

	private static Target opening(OpeningBalances.Info o, long partnerId) {
		return new Target(OPENING_BALANCE, o.id(), "opening_balance_id", partnerId, null, null, o.balanceDate(),
				o.balanceDate(), o.amount(), BigDecimal.ZERO, o.allocated());
	}

}
