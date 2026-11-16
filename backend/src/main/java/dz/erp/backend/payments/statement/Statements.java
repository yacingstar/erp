package dz.erp.backend.payments.statement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.payments.opening.OpeningBalances;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer / supplier statements (relevés de compte), computed, never stored. Every line is an event that changed
 * what the partner owes (+) or is owed (-):
 * <pre>
 * OPENING_BALANCE  + amount (its balance date)        INVOICE        + TTC (document date)
 * CREDIT_NOTE      - TTC (document date)               PAYMENT        - amount (payment date; validated ones, also
 *                                                                       those later cancelled / bounced)
 * REFUND           + amount (payment date: money paid back to the customer / received back from the supplier,
 *                  prompt 24; validated ones, also those later cancelled / bounced)
 * BOUNCE / CANCELLATION  the opposite of the PAYMENT / REFUND (date of the bounce / cancellation)
 * </pre>
 * So, with no date range, the closing balance is EXACTLY the BLUEPRINT formula "opening balance + validated invoices
 * - validated credit notes - validated, not bounced, not cancelled payments" — the same number as the credit exposure
 * of sales (report 17), which reads the same rows through {@code SalesReceivables} + {@code CustomerPaymentTotals}.
 * (A cancelled payment can never be bounced afterwards and a bounced one can't be cancelled, so nothing is counted
 * twice.) With {@code from}: the opening line is the sum of everything dated before it.
 */
@Service
@Transactional(readOnly = true)
public class Statements {

	/** Order of the lines of the same day. */
	private static final List<String> KIND_ORDER = List.of("OPENING_BALANCE", "INVOICE", "CREDIT_NOTE", "PAYMENT",
			"REFUND", "BOUNCE", "CANCELLATION");

	private record Event(LocalDate date, String kind, long id, String number, String reference, String method,
			BigDecimal amount) {
	}

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	private final OpeningBalances openingBalances;

	private final CustomerDirectory customers;

	private final SupplierDirectory suppliers;

	private final JdbcClient jdbc;

	Statements(SalesReceivables receivables, PurchasePayables payables, OpeningBalances openingBalances,
			CustomerDirectory customers, SupplierDirectory suppliers, JdbcClient jdbc) {
		this.receivables = receivables;
		this.payables = payables;
		this.openingBalances = openingBalances;
		this.customers = customers;
		this.suppliers = suppliers;
		this.jdbc = jdbc;
	}

	public StatementDto.Statement customer(long customerId, LocalDate from, LocalDate to) {
		CustomerDirectory.CustomerInfo c = customers.customer(customerId).orElseThrow(Errors::notFound);
		List<Event> events = new ArrayList<>();
		openingBalances.ofCustomer(customerId).ifPresent(o -> events.add(new Event(o.balanceDate(), "OPENING_BALANCE",
				o.id(), null, null, null, o.amount())));
		for (SalesReceivables.StatementDocument d : receivables.statementDocuments(customerId)) {
			boolean invoice = "INVOICE".equals(d.docType());
			events.add(new Event(d.docDate(), d.docType(), d.id(), d.number(), d.sourceNumber(), null,
					invoice ? d.totalTtc() : d.totalTtc().negate()));
		}
		events.addAll(payments(true, customerId));
		return build(OpeningBalances.CUSTOMER, c.id(), c.code(), c.name(), true, events, from, to);
	}

	public StatementDto.Statement supplier(long supplierId, LocalDate from, LocalDate to) {
		SupplierDirectory.SupplierInfo s = suppliers.supplier(supplierId).orElseThrow(Errors::notFound);
		List<Event> events = new ArrayList<>();
		openingBalances.ofSupplier(supplierId).ifPresent(o -> events.add(new Event(o.balanceDate(), "OPENING_BALANCE",
				o.id(), null, null, null, o.amount())));
		for (PurchasePayables.StatementDocument d : payables.statementDocuments(supplierId)) {
			boolean invoice = "INVOICE".equals(d.docType());
			events.add(new Event(d.docDate(), d.docType(), d.id(), d.number(),
					invoice ? d.supplierInvoiceNumber() : d.sourceNumber(), null,
					invoice ? d.totalTtc() : d.totalTtc().negate()));
		}
		events.addAll(payments(false, supplierId));
		return build(OpeningBalances.SUPPLIER, s.id(), s.code(), s.name(), false, events, from, to);
	}

	/**
	 * The partner's validated payments (also cancelled / bounced later), both directions: a PAYMENT (IN of a customer,
	 * OUT of a supplier) lowers the balance, a REFUND (the other direction, prompt 24) raises it; a bounce or a
	 * cancellation is the opposite line, on its own date.
	 */
	private List<Event> payments(boolean customer, long partnerId) {
		List<Event> out = new ArrayList<>();
		String normal = customer ? "IN" : "OUT";
		jdbc.sql("""
				SELECT id, direction, number, payment_date, method, amount, instrument_number, instrument_status,
				       bounced_at, bounce_reason, status, cancelled_at, cancel_reason
				  FROM payment
				 WHERE company_id = :company AND %s = :partner AND status IN ('VALIDATED', 'CANCELLED')
				 ORDER BY payment_date, id""".formatted(customer ? "customer_id" : "supplier_id"))
			.param("company", CompanyScope.current().companyId())
			.param("partner", partnerId)
			.query((rs, i) -> {
				long id = rs.getLong("id");
				String number = rs.getString("number");
				boolean refund = !normal.equals(rs.getString("direction"));
				BigDecimal effect = refund ? rs.getBigDecimal("amount") : rs.getBigDecimal("amount").negate();
				String method = rs.getString("method");
				out.add(new Event(rs.getObject("payment_date", LocalDate.class), refund ? "REFUND" : "PAYMENT", id,
						number, rs.getString("instrument_number"), method, effect));
				if ("BOUNCED".equals(rs.getString("instrument_status"))) {
					out.add(new Event(rs.getTimestamp("bounced_at").toInstant().atZone(AlgeriaTime.ZONE).toLocalDate(),
							"BOUNCE", id, number, rs.getString("bounce_reason"), method, effect.negate()));
				}
				if ("CANCELLED".equals(rs.getString("status"))) {
					out.add(new Event(rs.getTimestamp("cancelled_at").toInstant().atZone(AlgeriaTime.ZONE).toLocalDate(),
							"CANCELLATION", id, number, rs.getString("cancel_reason"), method, effect.negate()));
				}
				return id;
			})
			.list();
		return out;
	}

	private static StatementDto.Statement build(String partnerType, long partnerId, String code, String name,
			boolean customer, List<Event> events, LocalDate from, LocalDate to) {
		events.sort(Comparator.comparing(Event::date).thenComparing(e -> KIND_ORDER.indexOf(e.kind()))
			.thenComparingLong(Event::id));
		BigDecimal opening = BigDecimal.ZERO.setScale(2);
		BigDecimal balance;
		BigDecimal debit = BigDecimal.ZERO.setScale(2);
		BigDecimal credit = BigDecimal.ZERO.setScale(2);
		List<StatementDto.Line> lines = new ArrayList<>();
		for (Event e : events) {
			if (from != null && e.date().isBefore(from)) {
				opening = opening.add(e.amount());
			}
		}
		balance = opening;
		for (Event e : events) {
			if ((from != null && e.date().isBefore(from)) || (to != null && e.date().isAfter(to))) {
				continue;
			}
			balance = balance.add(e.amount());
			// customer account: + = debit; supplier account: + = credit (what we owe it goes up)
			boolean debitSide = customer == (e.amount().signum() > 0);
			BigDecimal abs = e.amount().abs();
			BigDecimal lineDebit = debitSide ? abs : BigDecimal.ZERO.setScale(2);
			BigDecimal lineCredit = debitSide ? BigDecimal.ZERO.setScale(2) : abs;
			debit = debit.add(lineDebit);
			credit = credit.add(lineCredit);
			lines.add(new StatementDto.Line(e.date(), e.kind(), e.id(), e.number(), e.reference(), e.method(),
					lineDebit, lineCredit, e.amount(), balance));
		}
		return new StatementDto.Statement(partnerType, partnerId, code, name, from, to, "DZD", opening,
				List.copyOf(lines), debit, credit, balance);
	}

}
