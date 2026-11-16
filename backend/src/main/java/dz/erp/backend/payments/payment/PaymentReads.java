package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.payments.opening.OpeningBalances;
import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lists and details of payments, the cheque / traite portfolio, and the open items of a partner (read only).
 * Payments are not limited by depot (a payment has no depot); a cash box of another depot is still never usable.
 */
@Service
@Transactional(readOnly = true)
public class PaymentReads {

	public static final Map<String, String> SORTABLE = Map.of("paymentDate", "paymentDate", "number", "number",
			"amount", "amount", "createdAt", "createdAt");

	public static final Map<String, String> INSTRUMENT_SORTABLE = Map.of("instrumentDueDate", "instrumentDueDate",
			"paymentDate", "paymentDate", "amount", "amount");

	/**
	 * All optional. {@code q}: our number or the cheque / traite number contains it. {@code treasuryAccountId}: the
	 * account of the payment (cash box, bank account, account a cheque was deposited on).
	 */
	public record Filter(String direction, String status, String method, Long customerId, Long supplierId,
			LocalDate from, LocalDate to, String q, String instrumentStatus, Long treasuryAccountId) {
	}

	private final PaymentRepository payments;

	private final PaymentAllocations allocations;

	private final PaymentTargets targets;

	private final CustomerDirectory customers;

	private final SupplierDirectory suppliers;

	private final TreasuryAccounts accounts;

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	private final OpeningBalances openingBalances;

	private final JdbcClient jdbc;

	private final RefundTargets refundTargets;

	PaymentReads(PaymentRepository payments, PaymentAllocations allocations, PaymentTargets targets,
			CustomerDirectory customers, SupplierDirectory suppliers, TreasuryAccounts accounts,
			SalesReceivables receivables, PurchasePayables payables, OpeningBalances openingBalances,
			JdbcClient jdbc, RefundTargets refundTargets) {
		this.refundTargets = refundTargets;
		this.payments = payments;
		this.allocations = allocations;
		this.targets = targets;
		this.customers = customers;
		this.suppliers = suppliers;
		this.accounts = accounts;
		this.receivables = receivables;
		this.payables = payables;
		this.openingBalances = openingBalances;
		this.jdbc = jdbc;
	}

	public PageResponse<PaymentDto.ListItem> list(Filter f, Pageable pageable) {
		Specification<Payment> spec = Specs.inCompany(CompanyScope.current().companyId());
		spec = eq(spec, "direction", f.direction());
		spec = eq(spec, "status", f.status());
		spec = eq(spec, "method", f.method());
		spec = eq(spec, "customerId", f.customerId());
		spec = eq(spec, "supplierId", f.supplierId());
		spec = eq(spec, "instrumentStatus", f.instrumentStatus());
		spec = eq(spec, "treasuryAccountId", f.treasuryAccountId());
		if (f.from() != null) {
			spec = spec.and((root, q, cb) -> cb.greaterThanOrEqualTo(root.get("paymentDate"), f.from()));
		}
		if (f.to() != null) {
			spec = spec.and((root, q, cb) -> cb.lessThanOrEqualTo(root.get("paymentDate"), f.to()));
		}
		if (f.q() != null) {
			spec = spec.and((root, q, cb) -> cb.or(Specs.containsIgnoreCase(cb, root.get("number"), f.q()),
					Specs.containsIgnoreCase(cb, root.get("instrumentNumber"), f.q())));
		}
		Page<Payment> page = payments.findAll(spec, pageable);
		Function<Payment, PaymentDto.ListItem> mapper = listMapper(page.getContent());
		return PageResponse.of(page, mapper);
	}

	/**
	 * The cheque / traite portfolio (VALIDATED payments only): by instrument status, direction, method; with
	 * {@code dueWithinDays} = the ones still IN_HAND or DEPOSITED whose due date is at the latest today + N days
	 * (already past due ones included), soonest first.
	 */
	public PageResponse<PaymentDto.InstrumentItem> instruments(String instrumentStatus, String direction,
			String method, Integer dueWithinDays, Pageable pageable) {
		Specification<Payment> spec = Specs.<Payment>inCompany(CompanyScope.current().companyId())
			.and((root, q, cb) -> cb.and(cb.equal(root.get("status"), Payment.VALIDATED),
					root.get("method").in(Payment.CHEQUE, Payment.TRAITE)));
		spec = eq(spec, "instrumentStatus", instrumentStatus);
		spec = eq(spec, "direction", direction);
		spec = eq(spec, "method", method);
		if (dueWithinDays != null) {
			LocalDate limit = AlgeriaTime.today().plusDays(dueWithinDays);
			spec = spec.and((root, q, cb) -> cb.and(root.get("instrumentStatus").in(Payment.IN_HAND, Payment.DEPOSITED),
					cb.isNotNull(root.get("instrumentDueDate")),
					cb.lessThanOrEqualTo(root.get("instrumentDueDate"), limit)));
		}
		Page<Payment> page = payments.findAll(spec, pageable);
		Map<Long, String> names = partnerNames(page.getContent());
		return PageResponse.of(page, p -> new PaymentDto.InstrumentItem(p.getId(), p.getDirection(), p.getNumber(),
				p.getMethod(), p.getPaymentDate(), p.getAmount(), p.partnerId(), names.get(p.getId()),
				p.getInstrumentNumber(), p.getInstrumentBank(), p.getInstrumentDueDate(), p.getDrawerName(),
				p.getInstrumentStatus(), p.getTreasuryAccountId(), p.getDepositedAt(), p.getClearedAt(),
				p.getBouncedAt()));
	}

	public PaymentDto.Detail get(long id) {
		return detail(find(id));
	}

	Payment find(long id) {
		return payments.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

	/** What the partner still has to pay (oldest due first) and its advances. 404 for a partner of another company. */
	public PaymentDto.OpenItems openItems(String partnerType, long partnerId) {
		boolean in = OpeningBalances.CUSTOMER.equals(partnerType);
		if (in ? customers.customer(partnerId).isEmpty() : suppliers.supplier(partnerId).isEmpty()) {
			throw Errors.notFound();
		}
		List<PaymentDto.OpenItem> items = targets.open(in, partnerId).stream()
			.map(t -> new PaymentDto.OpenItem(t.type(), t.id(), t.number(), t.supplierInvoiceNumber(), t.docDate(),
					t.dueDate(), t.total(), t.credited(), t.paid(), t.remaining()))
			.toList();
		BigDecimal total = items.stream().map(PaymentDto.OpenItem::remaining).reduce(BigDecimal.ZERO, BigDecimal::add);
		return new PaymentDto.OpenItems(partnerType, partnerId, items, total, advances(in, partnerId));
	}

	/**
	 * What a REFUND of the partner can pay back (prompt 24): its credit notes on invoices paid too much and its
	 * advances, oldest first, with what can still be refunded ({@code remaining}). 404 for another company's partner.
	 */
	public PaymentDto.OpenItems refundItems(String partnerType, long partnerId) {
		boolean customer = OpeningBalances.CUSTOMER.equals(partnerType);
		if (customer ? customers.customer(partnerId).isEmpty() : suppliers.supplier(partnerId).isEmpty()) {
			throw Errors.notFound();
		}
		List<PaymentDto.OpenItem> items = refundTargets.open(customer, partnerId).stream()
			.map(t -> new PaymentDto.OpenItem(t.type(), t.id(), t.number(), t.supplierInvoiceNumber(), t.docDate(),
					t.dueDate(), t.total(), t.credited(), t.paid(), t.remaining()))
			.toList();
		BigDecimal total = items.stream().map(PaymentDto.OpenItem::remaining).reduce(BigDecimal.ZERO, BigDecimal::add);
		return new PaymentDto.OpenItems(partnerType, partnerId, items, total, advances(customer, partnerId));
	}

	/**
	 * Unallocated part of the partner's counting payments (its advances, "avances"): IN of a customer / OUT of a
	 * supplier, minus their allocations and the counting refunds that paid part of them back.
	 */
	public BigDecimal advances(boolean in, long partnerId) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(p.amount - COALESCE((SELECT SUM(a.amount) FROM payment_allocation a
				                                          WHERE a.company_id = p.company_id AND a.payment_id = p.id), 0)
				                             - COALESCE((SELECT SUM(a.amount) FROM payment_allocation a
				                                           JOIN payment r ON r.company_id = a.company_id AND r.id = a.payment_id
				                                          WHERE a.company_id = p.company_id AND a.refunded_payment_id = p.id
				                                            AND r.status = 'VALIDATED'
				                                            AND r.instrument_status IS DISTINCT FROM 'BOUNCED'), 0)), 0)
				  FROM payment p
				 WHERE p.company_id = :company AND p.%s = :partner AND p.direction = :direction AND %s"""
				.formatted(in ? "customer_id" : "supplier_id", PaymentAllocations.COUNTING))
			.param("company", CompanyScope.current().companyId())
			.param("partner", partnerId)
			.param("direction", in ? Payment.IN : Payment.OUT)
			.query(BigDecimal.class)
			.single();
	}

	/** The full payment, as every endpoint answers it. */
	PaymentDto.Detail detail(Payment p) {
		PaymentDto.Partner partner = partner(p);
		PaymentDto.AccountRef account = null;
		if (p.getTreasuryAccountId() != null) {
			TreasuryAccount a = accounts.byId(p.getTreasuryAccountId());
			account = new PaymentDto.AccountRef(a.getId(), a.getCode(), a.getName(), a.getKind());
		}
		PaymentDto.Instrument instrument = p.isInstrument()
				? new PaymentDto.Instrument(p.getInstrumentNumber(), p.getInstrumentBank(), p.getInstrumentDueDate(),
						p.getDrawerName(), p.getInstrumentStatus(), p.getDepositedAt(), p.getClearedAt(),
						p.getBouncedAt(), p.getBounceReason())
				: null;
		List<PaymentDto.Allocation> allocs = allocationsOf(p);
		BigDecimal allocated = allocs.stream().map(PaymentDto.Allocation::amount).reduce(BigDecimal.ZERO,
				BigDecimal::add);
		BigDecimal refunded = p.isRefund() ? BigDecimal.ZERO
				: allocations.refundsOfPayments(List.of(p.getId())).getOrDefault(p.getId(), BigDecimal.ZERO);
		List<PaymentDto.MovementRef> movements = jdbc.sql("""
				SELECT id, treasury_account_id, kind, amount, movement_date, cash_session_id, reversal_of_movement_id
				  FROM treasury_movement WHERE company_id = ? AND payment_id = ? ORDER BY id""")
			.params(p.getCompanyId(), p.getId())
			.query((rs, i) -> new PaymentDto.MovementRef(rs.getLong(1), rs.getLong(2), rs.getString(3),
					rs.getBigDecimal(4), rs.getTimestamp(5).toInstant(), rs.getObject(6, Long.class),
					rs.getObject(7, Long.class)))
			.list();
		return new PaymentDto.Detail(p.getId(), p.getDirection(), p.getStatus(), p.getNumber(), p.getPaymentDate(),
				p.getMethod(), p.getAmount(), p.getCurrency(), partner, account, instrument, allocs, allocated,
				p.getAmount().subtract(allocated).subtract(refunded), p.counts(), movements, p.getNotes(), p.getValidatedAt(),
				p.getValidatedBy(), p.getCancelledAt(), p.getCancelledBy(), p.getCancelReason(), p.getCreatedAt(),
				p.getUpdatedAt(), p.getVersion(), p.isRefund(), refunded);
	}

	PaymentDto.Partner partner(Payment p) {
		if (p.isCustomer()) {
			CustomerDirectory.CustomerInfo c = customers.customer(p.getCustomerId()).orElseThrow();
			return new PaymentDto.Partner(OpeningBalances.CUSTOMER, c.id(), c.code(), c.name());
		}
		SupplierDirectory.SupplierInfo s = suppliers.supplier(p.getSupplierId()).orElseThrow();
		return new PaymentDto.Partner(OpeningBalances.SUPPLIER, s.id(), s.code(), s.name());
	}

	/** The CURRENT customer / supplier data, as copied onto the payment at validation. */
	Payment.PartnerSnapshot snapshot(Payment p) {
		if (p.isCustomer()) {
			CustomerDirectory.CustomerInfo c = customers.customer(p.getCustomerId()).orElseThrow();
			return new Payment.PartnerSnapshot(c.name(), c.address(), c.wilaya(), c.rc(), c.nif(), c.nis(), c.ai());
		}
		SupplierDirectory.SupplierInfo s = suppliers.supplier(p.getSupplierId()).orElseThrow();
		return new Payment.PartnerSnapshot(s.name(), s.address(), s.wilaya(), s.rc(), s.nif(), s.nis(), s.ai());
	}

	/** The allocations of the payment with the number / dates of their targets. */
	List<PaymentDto.Allocation> allocationsOf(Payment p) {
		List<PaymentAllocations.Row> rows = allocations.ofPayment(p.getId());
		Set<Long> invoiceIds = new HashSet<>();
		rows.forEach(r -> {
			if (r.salesDocumentId() != null) {
				invoiceIds.add(r.salesDocumentId());
			}
			if (r.purchaseDocumentId() != null) {
				invoiceIds.add(r.purchaseDocumentId());
			}
		});
		if (p.isRefund()) {
			return refundAllocationsOf(p, rows);
		}
		Map<Long, SalesReceivables.InvoiceInfo> sales = p.isCustomer() ? receivables.invoices(invoiceIds).stream()
			.collect(Collectors.toMap(SalesReceivables.InvoiceInfo::id, Function.identity())) : Map.of();
		Map<Long, PurchasePayables.InvoiceInfo> purchases = p.isCustomer() ? Map.of()
				: payables.invoices(invoiceIds).stream()
					.collect(Collectors.toMap(PurchasePayables.InvoiceInfo::id, Function.identity()));
		OpeningBalances.Info opening = p.isCustomer() ? openingBalances.ofCustomer(p.getCustomerId()).orElse(null)
				: openingBalances.ofSupplier(p.getSupplierId()).orElse(null);
		return rows.stream().map(r -> {
			if (r.openingBalanceId() != null) {
				LocalDate date = opening != null && opening.id() == r.openingBalanceId() ? opening.balanceDate() : null;
				return new PaymentDto.Allocation(r.id(), PaymentTargets.OPENING_BALANCE, null, r.openingBalanceId(),
						null, null, null, null, date, date, r.amount());
			}
			if (r.salesDocumentId() != null) {
				SalesReceivables.InvoiceInfo i = sales.get(r.salesDocumentId());
				return new PaymentDto.Allocation(r.id(), PaymentTargets.INVOICE, r.salesDocumentId(), null, null, null,
						i == null ? null : i.number(), null, i == null ? null : i.docDate(),
						i == null ? null : i.dueDate(), r.amount());
			}
			PurchasePayables.InvoiceInfo i = purchases.get(r.purchaseDocumentId());
			return new PaymentDto.Allocation(r.id(), PaymentTargets.INVOICE, r.purchaseDocumentId(), null, null, null,
					i == null ? null : i.number(), i == null ? null : i.supplierInvoiceNumber(),
					i == null ? null : i.docDate(), i == null ? null : i.dueDate(), r.amount());
		}).toList();
	}

	/** The allocations of a refund: credit notes (number, date) and the payments whose advance it pays back. */
	private List<PaymentDto.Allocation> refundAllocationsOf(Payment p, List<PaymentAllocations.Row> rows) {
		Map<Long, String[]> notes = new HashMap<>();
		if (p.isCustomer()) {
			receivables.customerCreditNotes(p.getCustomerId()).forEach(c -> notes.put(c.id(),
					new String[] { c.number(), null, c.docDate().toString() }));
		}
		else {
			payables.supplierCreditNotes(p.getSupplierId()).forEach(c -> notes.put(c.id(),
					new String[] { c.number(), c.supplierInvoiceNumber(), c.docDate().toString() }));
		}
		List<Long> paymentIds = rows.stream().map(PaymentAllocations.Row::refundedPaymentId).filter(Objects::nonNull)
			.toList();
		Map<Long, Payment> refunded = paymentIds.isEmpty() ? Map.of()
				: payments.findByCompanyIdAndIdIn(p.getCompanyId(), paymentIds).stream()
					.collect(Collectors.toMap(Payment::getId, Function.identity()));
		return rows.stream().map(r -> {
			if (r.refundedPaymentId() != null) {
				Payment o = refunded.get(r.refundedPaymentId());
				LocalDate date = o == null ? null : o.getPaymentDate();
				return new PaymentDto.Allocation(r.id(), RefundTargets.ADVANCE, null, null, null, r.refundedPaymentId(),
						o == null ? null : o.getNumber(), null, date, date, r.amount());
			}
			long noteId = p.isCustomer() ? r.salesDocumentId() : r.purchaseDocumentId();
			String[] n = notes.get(noteId);
			LocalDate date = n == null ? null : LocalDate.parse(n[2]);
			return new PaymentDto.Allocation(r.id(), RefundTargets.CREDIT_NOTE, null, null, noteId, null,
					n == null ? null : n[0], n == null ? null : n[1], date, date, r.amount());
		}).toList();
	}

	private Function<Payment, PaymentDto.ListItem> listMapper(List<Payment> list) {
		Map<Long, BigDecimal> allocated = new HashMap<>();
		List<Long> ids = list.stream().map(Payment::getId).toList();
		if (!ids.isEmpty()) {
			jdbc.sql("""
					SELECT payment_id, SUM(amount) FROM payment_allocation
					 WHERE company_id = :company AND payment_id IN (:ids) GROUP BY payment_id""")
				.param("company", CompanyScope.current().companyId()).param("ids", ids)
				.query((rs, i) -> allocated.put(rs.getLong(1), rs.getBigDecimal(2))).list();
		}
		Map<Long, CustomerDirectory.CustomerInfo> cs = customers.customers(list.stream().map(Payment::getCustomerId)
			.filter(Objects::nonNull).collect(Collectors.toSet()));
		Map<Long, SupplierDirectory.SupplierInfo> ss = suppliers.suppliers(list.stream().map(Payment::getSupplierId)
			.filter(Objects::nonNull).collect(Collectors.toSet()));
		return p -> {
			BigDecimal a = allocated.getOrDefault(p.getId(), BigDecimal.ZERO);
			String code = p.isCustomer() ? cs.get(p.getCustomerId()).code() : ss.get(p.getSupplierId()).code();
			String name = p.isCustomer() ? cs.get(p.getCustomerId()).name() : ss.get(p.getSupplierId()).name();
			return new PaymentDto.ListItem(p.getId(), p.getDirection(), p.getStatus(), p.getNumber(),
					p.getPaymentDate(), p.getMethod(), p.getAmount(), p.getCurrency(), p.partnerId(), code, name,
					p.getTreasuryAccountId(), p.getInstrumentNumber(), p.getInstrumentDueDate(),
					p.getInstrumentStatus(), a, p.getAmount().subtract(a), p.getCreatedAt());
		};
	}

	private Map<Long, String> partnerNames(List<Payment> list) {
		Map<Long, CustomerDirectory.CustomerInfo> cs = customers.customers(list.stream().map(Payment::getCustomerId)
			.filter(Objects::nonNull).collect(Collectors.toSet()));
		Map<Long, SupplierDirectory.SupplierInfo> ss = suppliers.suppliers(list.stream().map(Payment::getSupplierId)
			.filter(Objects::nonNull).collect(Collectors.toSet()));
		Map<Long, String> out = new HashMap<>();
		list.forEach(p -> out.put(p.getId(), p.isCustomer() ? cs.get(p.getCustomerId()).name()
				: ss.get(p.getSupplierId()).name()));
		return out;
	}

	private static Specification<Payment> eq(Specification<Payment> spec, String property, Object value) {
		return value == null ? spec : spec.and((root, q, cb) -> cb.equal(root.get(property), value));
	}

}
