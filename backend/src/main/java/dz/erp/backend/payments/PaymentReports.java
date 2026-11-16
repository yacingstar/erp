package dz.erp.backend.payments;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import dz.erp.backend.payments.payment.PaymentAllocations;
import dz.erp.backend.payments.statement.Aging;
import dz.erp.backend.payments.statement.StatementDto;
import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.totals.InvoiceSettlement;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.ReportPage;
import dz.erp.backend.shared.web.ReportPage.Paging;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only payments / treasury figures for the dashboard, the cash journal and the accountant exports (public API of
 * the payments module). Balances are computed, never stored (BLUEPRINT Group 6). A cash box of a depot the user may
 * not use is left out (dashboard) or not found (cash journal), like on the treasury screens; payments themselves are
 * not depot-bound.
 */
@Service
@Transactional(readOnly = true)
public class PaymentReports {

	/** @param accounts the active cash boxes counted (the user's depots) */
	public record CashInBoxes(BigDecimal total, int accounts) {
	}

	/**
	 * Customer receivables at a date (the aging screen's totals): {@code total} = the customers' balance (due -
	 * credits), {@code overdue} = what is past its due date (buckets 0-30 to over 90).
	 */
	public record Receivables(BigDecimal total, BigDecimal overdue, int customers) {
	}

	/** Open amount of supplier invoices (remaining > 0) due in a period, and how many invoices. */
	public record PayablesDue(BigDecimal amount, int invoices) {
	}

	/** Cheques / traites still in hand or deposited (not cleared, not bounced) with a due date in a period. */
	public record InstrumentsDue(BigDecimal receivedAmount, int received, BigDecimal issuedAmount, int issued) {
	}

	/**
	 * One row of the cash journal: a movement ({@code MOVEMENT}), a session opening ({@code SESSION_OPEN}) or a
	 * closing ({@code SESSION_CLOSE}); {@code TOTAL} = the totals row. {@code balance}: the box balance after the row
	 * (the totals row: the closing balance). {@code adjustment}: an « Écart de caisse » movement of a session.
	 */
	public record CashJournalRow(String rowType, OffsetDateTime at, String kind, String label, String paymentNumber,
			String partnerName, BigDecimal amountIn, BigDecimal amountOut, BigDecimal balance, Long sessionId,
			BigDecimal openingAmount, BigDecimal expectedAmount, BigDecimal countedAmount, BigDecimal difference,
			boolean adjustment, boolean reversal) {
	}

	/** The cash journal of one cash box: the balance before the period, then one page of rows (+ totals). */
	public record CashJournal(long accountId, String accountCode, String accountName, String currency,
			LocalDate from, LocalDate to, BigDecimal openingBalance, ReportPage<CashJournalRow> page) {
	}

	/** A part of a payment: the invoice it pays (our number) or the opening balance ({@code number} null). */
	public record Allocated(String number, boolean openingBalance, BigDecimal amount) {
	}

	/** One line of the payments journal (a VALIDATED payment; a bounced cheque / traite keeps its row). */
	public record PaymentJournalRow(long id, String direction, String number, LocalDate paymentDate,
			String partnerName, String method, String instrumentNumber, String instrumentBank,
			LocalDate instrumentDueDate, String instrumentStatus, BigDecimal amount, String accountCode,
			String accountName, List<Allocated> allocations, String currency) {

		public boolean bounced() {
			return "BOUNCED".equals(instrumentStatus);
		}

	}

	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

	private static final int CHUNK = 500;

	private final JdbcClient jdbc;

	private final Aging aging;

	private final TreasuryAccounts accounts;

	private final PaymentAllocations allocations;

	private final SalesReceivables receivables;

	private final PurchasePayables payables;

	PaymentReports(JdbcClient jdbc, Aging aging, TreasuryAccounts accounts, PaymentAllocations allocations,
			SalesReceivables receivables, PurchasePayables payables) {
		this.jdbc = jdbc;
		this.aging = aging;
		this.accounts = accounts;
		this.allocations = allocations;
		this.receivables = receivables;
		this.payables = payables;
	}

	// ---------- dashboard ----------

	/** Sum of the balances of the active cash boxes the user may see (cash boxes of other depots left out). */
	public CashInBoxes cashInBoxes() {
		BigDecimal[] total = { ZERO };
		int[] count = { 0 };
		jdbc.sql("""
				SELECT a.depot_id, COALESCE((SELECT SUM(m.amount) FROM treasury_movement m
				                              WHERE m.company_id = a.company_id AND m.treasury_account_id = a.id), 0) AS balance
				  FROM treasury_account a
				 WHERE a.company_id = :company AND a.kind = 'CASH' AND a.active""")
			.param("company", CompanyScope.current().companyId())
			.query(rs -> {
				Long depot = rs.getObject("depot_id", Long.class);
				if (depot == null || DepotAccess.canUse(depot)) {
					total[0] = total[0].add(rs.getBigDecimal("balance"));
					count[0]++;
				}
			});
		return new CashInBoxes(total[0], count[0]);
	}

	/**
	 * The aging's amounts are always today's; only its buckets depend on its date. Taken the day BEFORE {@code asOf},
	 * an invoice due on {@code asOf} itself is "not due yet" and one due the day before is in the first bucket, so
	 * {@code overdue} = strictly past its due date.
	 */
	public Receivables receivables(LocalDate asOf) {
		StatementDto.Aging report = aging.customers(asOf.minusDays(1));
		StatementDto.AgingRow t = report.totals();
		return new Receivables(t.balance(), t.days0to30().add(t.days31to60()).add(t.days61to90()).add(t.over90()),
				report.rows().size());
	}

	public PayablesDue payablesDue(Period period) {
		List<PurchasePayables.InvoiceInfo> invoices = payables.supplierInvoices(null).stream()
			.filter(i -> !i.dueDate().isBefore(period.from()) && !i.dueDate().isAfter(period.to()))
			.toList();
		Map<Long, BigDecimal> paid = allocations.paidPurchaseInvoices(invoices.stream().map(PurchasePayables.InvoiceInfo::id).toList());
		BigDecimal amount = ZERO;
		int count = 0;
		for (PurchasePayables.InvoiceInfo i : invoices) {
			BigDecimal remaining = new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id())).remaining();
			if (remaining.signum() > 0) {
				amount = amount.add(remaining);
				count++;
			}
		}
		return new PayablesDue(amount, count);
	}

	public InstrumentsDue instrumentsDue(Period period) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'IN'), 0) AS in_amount,
				       COUNT(*) FILTER (WHERE direction = 'IN') AS in_count,
				       COALESCE(SUM(amount) FILTER (WHERE direction = 'OUT'), 0) AS out_amount,
				       COUNT(*) FILTER (WHERE direction = 'OUT') AS out_count
				  FROM payment
				 WHERE company_id = :company AND method IN ('CHEQUE', 'TRAITE') AND status = 'VALIDATED'
				   AND instrument_status IN ('IN_HAND', 'DEPOSITED')
				   AND instrument_due_date BETWEEN :from AND :to""")
			.param("company", CompanyScope.current().companyId())
			.param("from", period.from())
			.param("to", period.to())
			.query((rs, i) -> new InstrumentsDue(rs.getBigDecimal("in_amount"), rs.getInt("in_count"),
					rs.getBigDecimal("out_amount"), rs.getInt("out_count")))
			.single();
	}

	// ---------- cash journal ----------

	private static final String CASH_EVENTS = """
			WITH ev AS (
			  SELECT 'MOVEMENT' AS row_type, m.movement_date AS at, 1 AS ord, m.id AS rid, m.kind, m.label,
			         p.number AS payment_number, p.partner_name, m.amount, m.cash_session_id AS session_id,
			         NULL::numeric AS opening_amount, NULL::numeric AS expected_amount, NULL::numeric AS counted_amount,
			         NULL::numeric AS difference,
			         (EXISTS (SELECT 1 FROM cash_session s WHERE s.company_id = m.company_id AND s.opening_movement_id = m.id)
			          OR EXISTS (SELECT 1 FROM cash_session s WHERE s.company_id = m.company_id AND s.closing_movement_id = m.id))
			            AS adjustment,
			         m.reversal_of_movement_id IS NOT NULL AS reversal
			    FROM treasury_movement m
			    LEFT JOIN payment p ON p.company_id = m.company_id AND p.id = m.payment_id
			   WHERE m.company_id = :company AND m.treasury_account_id = :account
			     AND m.movement_date >= :start AND m.movement_date < :end
			  UNION ALL
			  SELECT 'SESSION_OPEN', s.opened_at, 0, s.id, NULL, NULL, NULL, NULL, 0, s.id, s.opening_amount, NULL, NULL,
			         NULL, FALSE, FALSE
			    FROM cash_session s
			   WHERE s.company_id = :company AND s.treasury_account_id = :account
			     AND s.opened_at >= :start AND s.opened_at < :end
			  UNION ALL
			  SELECT 'SESSION_CLOSE', s.closed_at, 2, s.id, NULL, NULL, NULL, NULL, 0, s.id, NULL, s.expected_amount,
			         s.counted_amount, s.difference, FALSE, FALSE
			    FROM cash_session s
			   WHERE s.company_id = :company AND s.treasury_account_id = :account AND s.status = 'CLOSED'
			     AND s.closed_at >= :start AND s.closed_at < :end),
			b AS (SELECT ev.*, CAST(:opening AS numeric) + SUM(amount) OVER (ORDER BY at, ord, rid
			                     ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS balance FROM ev)
			""";

	/**
	 * The cash journal of one cash box in a period: movements (money in / out, running balance), session openings
	 * (opening amount) and closings (expected, counted, difference). 404 for an account the user may not see; 400
	 * INVALID_REFERENCE for an account that is not a cash box.
	 */
	public CashJournal cashJournal(long accountId, Period period, Paging paging) {
		TreasuryAccount account = cashBox(accountId);
		Map<String, Object> params = cashParams(account, period);
		BigDecimal opening = (BigDecimal) params.get("opening");
		long count = jdbc.sql(CASH_EVENTS + "SELECT COUNT(*) FROM b").params(params).query(Long.class).single();
		CashJournalRow totals = jdbc.sql(CASH_EVENTS + """
				SELECT COALESCE(SUM(amount) FILTER (WHERE amount > 0), 0) AS amount_in,
				       COALESCE(-SUM(amount) FILTER (WHERE amount < 0), 0) AS amount_out,
				       COALESCE(SUM(difference), 0) AS difference FROM b""")
			.params(params)
			.query((rs, i) -> new CashJournalRow("TOTAL", null, null, null, null, null, rs.getBigDecimal("amount_in"),
					rs.getBigDecimal("amount_out"),
					opening.add(rs.getBigDecimal("amount_in")).subtract(rs.getBigDecimal("amount_out")), null, null, null,
					null, rs.getBigDecimal("difference"), false, false))
			.single();
		params.put("limit", paging.size());
		params.put("offset", paging.offset());
		List<CashJournalRow> rows = jdbc.sql(CASH_EVENTS + "SELECT * FROM b ORDER BY at, ord, rid LIMIT :limit OFFSET :offset")
			.params(params)
			.query((rs, i) -> cashRow(rs))
			.list();
		return new CashJournal(account.getId(), account.getCode(), account.getName(), account.getCurrency(),
				period.from(), period.to(), opening, ReportPage.of(rows, paging, count, totals));
	}

	/** Every row of the cash journal (Excel export), in order; then {@code totals} gets the totals row. */
	public CashJournal cashJournalRows(long accountId, Period period, Consumer<CashJournalRow> sink) {
		TreasuryAccount account = cashBox(accountId);
		Map<String, Object> params = cashParams(account, period);
		BigDecimal opening = (BigDecimal) params.get("opening");
		BigDecimal[] sums = { ZERO, ZERO, ZERO };
		long[] count = { 0 };
		jdbc.sql(CASH_EVENTS + "SELECT * FROM b ORDER BY at, ord, rid")
			.params(params)
			.query(rs -> {
				CashJournalRow row = cashRow(rs);
				count[0]++;
				if (row.amountIn() != null) {
					sums[0] = sums[0].add(row.amountIn());
				}
				if (row.amountOut() != null) {
					sums[1] = sums[1].add(row.amountOut());
				}
				if (row.difference() != null) {
					sums[2] = sums[2].add(row.difference());
				}
				sink.accept(row);
			});
		CashJournalRow totals = new CashJournalRow("TOTAL", null, null, null, null, null, sums[0], sums[1],
				opening.add(sums[0]).subtract(sums[1]), null, null, null, null, sums[2], false, false);
		return new CashJournal(account.getId(), account.getCode(), account.getName(), account.getCurrency(),
				period.from(), period.to(), opening,
				new ReportPage<>(List.of(), 0, 1, count[0], 1, totals));
	}

	/** A cash box offered by the cash journal's select (prompt 24: only reports.finance needed, not treasury.view). */
	public record CashBox(long id, String code, String name, boolean active) {
	}

	/**
	 * The company's cash boxes the user may see (those of the user's depots, archived ones too: an old journal can still
	 * be read), by code. Only what the select needs: no balance.
	 */
	public List<CashBox> cashBoxes() {
		return accounts.list(TreasuryAccount.CASH, ArchiveFilter.ALL).stream()
			.map(a -> new CashBox(a.id(), a.code(), a.name(), a.active()))
			.toList();
	}

	private TreasuryAccount cashBox(long accountId) {
		TreasuryAccount account = accounts.find(accountId);
		if (!account.isCash()) {
			throw Errors.invalidReference("accountId", accountId);
		}
		return account;
	}

	private Map<String, Object> cashParams(TreasuryAccount account, Period period) {
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		params.put("account", account.getId());
		params.put("start", period.startInstant());
		params.put("end", period.endInstant());
		BigDecimal opening = jdbc.sql("""
				SELECT COALESCE(SUM(amount), 0) FROM treasury_movement
				 WHERE company_id = :company AND treasury_account_id = :account AND movement_date < :start""")
			.params(params)
			.query(BigDecimal.class)
			.single();
		params.put("opening", opening);
		return params;
	}

	private static CashJournalRow cashRow(java.sql.ResultSet rs) throws java.sql.SQLException {
		BigDecimal amount = rs.getBigDecimal("amount");
		boolean movement = "MOVEMENT".equals(rs.getString("row_type"));
		return new CashJournalRow(rs.getString("row_type"), rs.getObject("at", OffsetDateTime.class),
				rs.getString("kind"), rs.getString("label"), rs.getString("payment_number"), rs.getString("partner_name"),
				movement && amount.signum() > 0 ? amount : null, movement && amount.signum() < 0 ? amount.negate() : null,
				rs.getBigDecimal("balance"), rs.getObject("session_id", Long.class), rs.getBigDecimal("opening_amount"),
				rs.getBigDecimal("expected_amount"), rs.getBigDecimal("counted_amount"), rs.getBigDecimal("difference"),
				rs.getBoolean("adjustment"), rs.getBoolean("reversal"));
	}

	// ---------- payments journal ----------

	/**
	 * The VALIDATED payments of the period ({@code direction} IN, OUT or null = both), in date then number order, with
	 * the invoices they pay. Read by chunks of 500 (keyset), so a long period never sits in memory.
	 */
	public void paymentsJournal(Period period, String direction, Consumer<PaymentJournalRow> sink) {
		if (direction != null && !direction.equals("IN") && !direction.equals("OUT")) {
			throw Errors.validation("direction", "IN ou OUT");
		}
		long company = CompanyScope.current().companyId();
		LocalDate lastDate = null;
		String lastNumber = null;
		long lastId = 0;
		while (true) {
			Map<String, Object> params = new HashMap<>();
			params.put("company", company);
			params.put("from", period.from());
			params.put("to", period.to());
			params.put("chunk", CHUNK);
			StringBuilder where = new StringBuilder();
			if (direction != null) {
				where.append(" AND p.direction = :direction");
				params.put("direction", direction);
			}
			if (lastDate != null) {
				where.append(" AND (p.payment_date, p.number, p.id) > (:lastDate, :lastNumber, :lastId)");
				params.put("lastDate", lastDate);
				params.put("lastNumber", lastNumber);
				params.put("lastId", lastId);
			}
			List<PaymentJournalRow> rows = jdbc.sql("""
					SELECT p.id, p.direction, p.number, p.payment_date, p.partner_name, p.method, p.instrument_number,
					       p.instrument_bank, p.instrument_due_date, p.instrument_status, p.amount, p.currency,
					       a.code AS account_code, a.name AS account_name
					  FROM payment p
					  LEFT JOIN treasury_account a ON a.company_id = p.company_id AND a.id = p.treasury_account_id
					 WHERE p.company_id = :company AND p.status = 'VALIDATED' AND p.payment_date BETWEEN :from AND :to"""
					+ where + " ORDER BY p.payment_date, p.number, p.id LIMIT :chunk")
				.params(params)
				.query((rs, i) -> new PaymentJournalRow(rs.getLong("id"), rs.getString("direction"), rs.getString("number"),
						rs.getObject("payment_date", LocalDate.class), rs.getString("partner_name"), rs.getString("method"),
						rs.getString("instrument_number"), rs.getString("instrument_bank"),
						rs.getObject("instrument_due_date", LocalDate.class), rs.getString("instrument_status"),
						rs.getBigDecimal("amount"), rs.getString("account_code"), rs.getString("account_name"), List.of(),
						rs.getString("currency")))
				.list();
			if (rows.isEmpty()) {
				return;
			}
			Map<Long, List<Allocated>> parts = allocationsOf(company, rows.stream().map(PaymentJournalRow::id).toList());
			for (PaymentJournalRow r : rows) {
				sink.accept(new PaymentJournalRow(r.id(), r.direction(), r.number(), r.paymentDate(), r.partnerName(),
						r.method(), r.instrumentNumber(), r.instrumentBank(), r.instrumentDueDate(), r.instrumentStatus(),
						r.amount(), r.accountCode(), r.accountName(), parts.getOrDefault(r.id(), List.of()), r.currency()));
			}
			PaymentJournalRow last = rows.getLast();
			lastDate = last.paymentDate();
			lastNumber = last.number();
			lastId = last.id();
		}
	}

	/** payment id → its allocations, with the invoice numbers (sales / purchases public APIs). */
	private Map<Long, List<Allocated>> allocationsOf(long company, List<Long> paymentIds) {
		record Row(long paymentId, Long sales, Long purchase, Long opening, BigDecimal amount) {
		}
		List<Row> rows = jdbc.sql("""
				SELECT payment_id, sales_document_id, purchase_document_id, opening_balance_id, amount
				  FROM payment_allocation WHERE company_id = :company AND payment_id IN (:ids) ORDER BY payment_id, id""")
			.param("company", company)
			.param("ids", paymentIds)
			.query((rs, i) -> new Row(rs.getLong("payment_id"), rs.getObject("sales_document_id", Long.class),
					rs.getObject("purchase_document_id", Long.class), rs.getObject("opening_balance_id", Long.class),
					rs.getBigDecimal("amount")))
			.list();
		Map<Long, String> numbers = new HashMap<>();
		receivables.invoices(rows.stream().map(Row::sales).filter(java.util.Objects::nonNull).toList())
			.forEach(i -> numbers.put(i.id(), i.number()));
		Map<Long, String> purchaseNumbers = new HashMap<>();
		payables.invoices(rows.stream().map(Row::purchase).filter(java.util.Objects::nonNull).toList())
			.forEach(i -> purchaseNumbers.put(i.id(), i.number()));
		Map<Long, List<Allocated>> out = new HashMap<>();
		for (Row r : rows) {
			Allocated a = r.opening() != null ? new Allocated(null, true, r.amount())
					: new Allocated(r.sales() != null ? numbers.get(r.sales()) : purchaseNumbers.get(r.purchase()), false,
							r.amount());
			out.computeIfAbsent(r.paymentId(), k -> new ArrayList<>()).add(a);
		}
		return out;
	}

}
