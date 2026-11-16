package dz.erp.backend.payments.statement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.payments.opening.OpeningBalances;
import dz.erp.backend.payments.payment.PaymentAllocations;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.totals.InvoiceSettlement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Debt aging (balance âgée) of every customer / supplier of the company, computed, never stored (reports.finance):
 * <pre>
 * per invoice       remaining = TTC - validated credit notes - allocations of counting payments
 *                   + counting refunds allocated to its credit notes (prompt 24: the over-payment paid back)
 * opening balance   remaining = amount - allocations of counting payments   (its balance date = its due date)
 * days past due     = asOf - due date (the invoice date when it has no due date)
 * buckets           not yet due (< 0), 0-30, 31-60, 61-90, over 90 days
 * credits           advances (unallocated part of counting payments, minus the counting refunds that paid part of
 *                   them back) + any negative remaining (paid / credited too much, a negative opening balance): they
 *                   lower the balance but belong to no bucket
 * refunds of an advance whose payment no longer counts (bounced / cancelled after the refund): owed again, in the
 *                   bucket of the refund's date
 * balance           totalDue - credits = the partner's balance (same number as the statement and the exposure)
 * </pre>
 * The amounts are today's (payments made after asOf are counted too); asOf only moves the buckets.
 */
@Service
@Transactional(readOnly = true)
public class Aging {

	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

	/** The open amounts of one partner while the report is built. */
	private static final class Acc {

		BigDecimal notDue = ZERO;

		BigDecimal d30 = ZERO;

		BigDecimal d60 = ZERO;

		BigDecimal d90 = ZERO;

		BigDecimal over = ZERO;

		BigDecimal credits = ZERO;

		void add(BigDecimal remaining, LocalDate dueDate, LocalDate asOf) {
			if (remaining.signum() < 0) {
				credits = credits.add(remaining.negate());
				return;
			}
			if (remaining.signum() == 0) {
				return;
			}
			long days = ChronoUnit.DAYS.between(dueDate, asOf);
			if (days < 0) {
				notDue = notDue.add(remaining);
			}
			else if (days <= 30) {
				d30 = d30.add(remaining);
			}
			else if (days <= 60) {
				d60 = d60.add(remaining);
			}
			else if (days <= 90) {
				d90 = d90.add(remaining);
			}
			else {
				over = over.add(remaining);
			}
		}

		BigDecimal due() {
			return notDue.add(d30).add(d60).add(d90).add(over);
		}

		boolean isEmpty() {
			return due().signum() == 0 && credits.signum() == 0;
		}

	}

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	private final PaymentAllocations allocations;

	private final CustomerDirectory customers;

	private final SupplierDirectory suppliers;

	private final JdbcClient jdbc;

	Aging(SalesReceivables receivables, PurchasePayables payables, PaymentAllocations allocations,
			CustomerDirectory customers, SupplierDirectory suppliers, JdbcClient jdbc) {
		this.receivables = receivables;
		this.payables = payables;
		this.allocations = allocations;
		this.customers = customers;
		this.suppliers = suppliers;
		this.jdbc = jdbc;
	}

	public StatementDto.Aging customers(LocalDate asOf) {
		Map<Long, Acc> byPartner = new HashMap<>();
		List<SalesReceivables.InvoiceInfo> invoices = receivables.customerInvoices(null);
		Map<Long, BigDecimal> paid = allocations.paidSalesInvoices(invoices.stream().map(SalesReceivables.InvoiceInfo::id).toList());
		Map<Long, BigDecimal> refundedPerInvoice = new HashMap<>();
		List<SalesReceivables.CreditNoteInfo> notes = receivables.customerCreditNotes(null);
		Map<Long, BigDecimal> refunded = allocations.refundedSalesCreditNotes(
				notes.stream().map(SalesReceivables.CreditNoteInfo::id).toList());
		notes.forEach(n -> refundedPerInvoice.merge(n.invoiceId(), refunded.getOrDefault(n.id(), BigDecimal.ZERO),
				BigDecimal::add));
		for (SalesReceivables.InvoiceInfo i : invoices) {
			BigDecimal remaining = new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id())).remaining()
				.add(refundedPerInvoice.getOrDefault(i.id(), BigDecimal.ZERO));
			acc(byPartner, i.customerId()).add(remaining, i.dueDate(), asOf);
		}
		openingAndAdvances(true, byPartner, asOf);
		Map<Long, CustomerDirectory.CustomerInfo> names = customers.customers(byPartner.keySet());
		List<StatementDto.AgingRow> rows = new ArrayList<>();
		byPartner.forEach((id, a) -> {
			if (!a.isEmpty()) {
				rows.add(row(id, names.get(id).code(), names.get(id).name(), a));
			}
		});
		return report(OpeningBalances.CUSTOMER, asOf, rows);
	}

	public StatementDto.Aging suppliers(LocalDate asOf) {
		Map<Long, Acc> byPartner = new HashMap<>();
		List<PurchasePayables.InvoiceInfo> invoices = payables.supplierInvoices(null);
		Map<Long, BigDecimal> paid = allocations.paidPurchaseInvoices(invoices.stream().map(PurchasePayables.InvoiceInfo::id).toList());
		Map<Long, BigDecimal> refundedPerInvoice = new HashMap<>();
		List<PurchasePayables.CreditNoteInfo> notes = payables.supplierCreditNotes(null);
		Map<Long, BigDecimal> refunded = allocations.refundedPurchaseCreditNotes(
				notes.stream().map(PurchasePayables.CreditNoteInfo::id).toList());
		notes.forEach(n -> refundedPerInvoice.merge(n.invoiceId(), refunded.getOrDefault(n.id(), BigDecimal.ZERO),
				BigDecimal::add));
		for (PurchasePayables.InvoiceInfo i : invoices) {
			BigDecimal remaining = new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id())).remaining()
				.add(refundedPerInvoice.getOrDefault(i.id(), BigDecimal.ZERO));
			acc(byPartner, i.supplierId()).add(remaining, i.dueDate(), asOf);
		}
		openingAndAdvances(false, byPartner, asOf);
		Map<Long, SupplierDirectory.SupplierInfo> names = suppliers.suppliers(byPartner.keySet());
		List<StatementDto.AgingRow> rows = new ArrayList<>();
		byPartner.forEach((id, a) -> {
			if (!a.isEmpty()) {
				rows.add(row(id, names.get(id).code(), names.get(id).name(), a));
			}
		});
		return report(OpeningBalances.SUPPLIER, asOf, rows);
	}

	/** Opening balances (remaining after allocations) and advances (unallocated counting payments). */
	private void openingAndAdvances(boolean customer, Map<Long, Acc> byPartner, LocalDate asOf) {
		String partner = customer ? "customer_id" : "supplier_id";
		long company = CompanyScope.current().companyId();
		jdbc.sql("""
				SELECT o.%s AS partner, o.balance_date, o.amount - COALESCE((
				         SELECT SUM(a.amount) FROM payment_allocation a
				           JOIN payment p ON p.company_id = a.company_id AND p.id = a.payment_id
				          WHERE a.company_id = o.company_id AND a.opening_balance_id = o.id AND %s), 0) AS remaining
				  FROM opening_balance o
				 WHERE o.company_id = :company AND o.%s IS NOT NULL""".formatted(partner, PaymentAllocations.COUNTING,
				partner))
			.param("company", company)
			.query((rs, i) -> {
				acc(byPartner, rs.getLong("partner")).add(rs.getBigDecimal("remaining"),
						rs.getObject("balance_date", LocalDate.class), asOf);
				return null;
			})
			.list();
		// advances: free part of counting payments, minus the counting refunds that paid part of them back
		jdbc.sql("""
				SELECT p.%s AS partner,
				       SUM(p.amount - COALESCE((SELECT SUM(a.amount) FROM payment_allocation a
				                                 WHERE a.company_id = p.company_id AND a.payment_id = p.id), 0)
				                    - COALESCE((SELECT SUM(a.amount) FROM payment_allocation a
				                                  JOIN payment r ON r.company_id = a.company_id AND r.id = a.payment_id
				                                 WHERE a.company_id = p.company_id AND a.refunded_payment_id = p.id
				                                   AND r.status = 'VALIDATED'
				                                   AND r.instrument_status IS DISTINCT FROM 'BOUNCED'), 0)) AS free
				  FROM payment p
				 WHERE p.company_id = :company AND p.direction = :direction AND p.%s IS NOT NULL AND %s
				 GROUP BY p.%s""".formatted(partner, partner, PaymentAllocations.COUNTING, partner))
			.param("company", company)
			.param("direction", customer ? "IN" : "OUT")
			.query((rs, i) -> {
				BigDecimal free = rs.getBigDecimal("free");
				if (free.signum() != 0) {
					Acc a = acc(byPartner, rs.getLong("partner"));
					a.credits = a.credits.add(free);
				}
				return null;
			})
			.list();
		// a counting refund of an advance whose payment no longer counts (bounced / cancelled later): the money paid
		// back is owed again, from the refund's date
		jdbc.sql("""
				SELECT r.%s AS partner, r.payment_date, SUM(a.amount) AS amount
				  FROM payment_allocation a
				  JOIN payment r ON r.company_id = a.company_id AND r.id = a.payment_id
				  JOIN payment p ON p.company_id = a.company_id AND p.id = a.refunded_payment_id
				 WHERE a.company_id = :company AND r.%s IS NOT NULL
				   AND r.status = 'VALIDATED' AND r.instrument_status IS DISTINCT FROM 'BOUNCED'
				   AND NOT (%s)
				 GROUP BY r.%s, r.payment_date""".formatted(partner, partner, PaymentAllocations.COUNTING, partner))
			.param("company", company)
			.query((rs, i) -> {
				acc(byPartner, rs.getLong("partner")).add(rs.getBigDecimal("amount"),
						rs.getObject("payment_date", LocalDate.class), asOf);
				return null;
			})
			.list();
	}

	private static Acc acc(Map<Long, Acc> byPartner, long partnerId) {
		return byPartner.computeIfAbsent(partnerId, id -> new Acc());
	}

	private static StatementDto.AgingRow row(Long id, String code, String name, Acc a) {
		return new StatementDto.AgingRow(id, code, name, a.notDue, a.d30, a.d60, a.d90, a.over, a.due(), a.credits,
				a.due().subtract(a.credits));
	}

	private static StatementDto.Aging report(String type, LocalDate asOf, List<StatementDto.AgingRow> rows) {
		rows.sort(Comparator.comparing(StatementDto.AgingRow::partnerCode));
		Acc total = new Acc();
		for (StatementDto.AgingRow r : rows) {
			total.notDue = total.notDue.add(r.notDue());
			total.d30 = total.d30.add(r.days0to30());
			total.d60 = total.d60.add(r.days31to60());
			total.d90 = total.d90.add(r.days61to90());
			total.over = total.over.add(r.over90());
			total.credits = total.credits.add(r.credits());
		}
		return new StatementDto.Aging(type, asOf, List.copyOf(rows), row(null, null, null, total));
	}

}
