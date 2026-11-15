package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Movements typed by a user (BLUEPRINT Group 6): an EXPENSE (with its label) or another in / out movement on one
 * account, and transfers between two of our accounts (TRANSFER_OUT + TRANSFER_IN linked by
 * {@code transfer_counterpart_id}, e.g. caisse → banque). On a cash box they go into its OPEN session (else 409
 * NO_OPEN_CASH_SESSION). Each request is ONE transaction: a transfer writes both legs or none. Also: the movement
 * history of an account.
 */
@Service
@Transactional
public class TreasuryMovements {

	static final String MOVEMENT_SELECT = """
			SELECT m.id, m.treasury_account_id, a.code AS account_code, m.movement_date, m.kind, m.amount, m.label,
			       m.payment_id, p.number AS payment_number, m.cash_session_id, m.reversal_of_movement_id,
			       m.transfer_counterpart_id, m.created_by
			  FROM treasury_movement m
			  JOIN treasury_account a ON a.company_id = m.company_id AND a.id = m.treasury_account_id
			  LEFT JOIN payment p ON p.company_id = m.company_id AND p.id = m.payment_id""";

	private final TreasuryAccounts accounts;

	private final TreasuryLedger ledger;

	private final JdbcClient jdbc;

	TreasuryMovements(TreasuryAccounts accounts, TreasuryLedger ledger, JdbcClient jdbc) {
		this.accounts = accounts;
		this.ledger = ledger;
		this.jdbc = jdbc;
	}

	public TreasuryDto.Movement record(TreasuryDto.MovementRequest r) {
		TreasuryAccount account = accounts.requireUsable(r.accountId(), "accountId");
		TreasuryAccess.requireMovementOn(account);
		if (TreasuryLedger.EXPENSE.equals(r.kind()) && r.label() == null) {
			throw Errors.validation("label", "obligatoire pour une dépense");
		}
		BigDecimal signed = TreasuryLedger.OTHER_IN.equals(r.kind()) ? r.amount() : r.amount().negate();
		TreasuryLedger.Movement m = ledger.post(account, r.kind(), signed, null, r.label(), null);
		return movement(m.id());
	}

	public TreasuryDto.Transfer transfer(TreasuryDto.TransferRequest r) {
		if (r.fromAccountId().equals(r.toAccountId())) {
			throw Errors.validation("toAccountId", "doit être différent du compte de départ");
		}
		TreasuryAccount from = accounts.requireUsable(r.fromAccountId(), "fromAccountId");
		TreasuryAccount to = accounts.requireUsable(r.toAccountId(), "toAccountId");
		if (!from.getCurrency().equals(to.getCurrency())) {
			throw new ApiException(HttpStatus.CONFLICT, "CURRENCY_MISMATCH",
					"Les deux comptes n'ont pas la même devise.",
					Map.of("fromCurrency", from.getCurrency(), "toCurrency", to.getCurrency()));
		}
		String label = r.label() != null ? r.label() : "Virement " + from.getCode() + " → " + to.getCode();
		TreasuryLedger.Movement out = ledger.post(from, TreasuryLedger.TRANSFER_OUT, r.amount().negate(), null, label,
				null);
		TreasuryLedger.Movement in = ledger.post(to, TreasuryLedger.TRANSFER_IN, r.amount(), null, label, out.id());
		return new TreasuryDto.Transfer(movement(out.id()), movement(in.id()));
	}

	/** Movements of an account, newest first; {@code from} / {@code to} = dates in Algiers (both included). */
	@Transactional(readOnly = true)
	public PageResponse<TreasuryDto.Movement> history(long accountId, LocalDate from, LocalDate to, int page,
			int size) {
		TreasuryAccount account = accounts.find(accountId);
		long companyId = CompanyScope.current().companyId();
		Instant start = from == null ? null : from.atStartOfDay(AlgeriaTime.ZONE).toInstant();
		Instant end = to == null ? null : to.plusDays(1).atStartOfDay(AlgeriaTime.ZONE).toInstant();
		String where = """
				 WHERE m.company_id = :company AND m.treasury_account_id = :account
				   AND (CAST(:start AS timestamptz) IS NULL OR m.movement_date >= CAST(:start AS timestamptz))
				   AND (CAST(:end AS timestamptz) IS NULL OR m.movement_date < CAST(:end AS timestamptz))""";
		long total = jdbc.sql("SELECT COUNT(*) FROM treasury_movement m " + where)
			.param("company", companyId).param("account", account.getId())
			.param("start", start == null ? null : java.sql.Timestamp.from(start))
			.param("end", end == null ? null : java.sql.Timestamp.from(end))
			.query(Long.class).single();
		List<TreasuryDto.Movement> items = jdbc.sql(MOVEMENT_SELECT + " " + where
				+ " ORDER BY m.movement_date DESC, m.id DESC LIMIT :size OFFSET :offset")
			.param("company", companyId).param("account", account.getId())
			.param("start", start == null ? null : java.sql.Timestamp.from(start))
			.param("end", end == null ? null : java.sql.Timestamp.from(end))
			.param("size", size).param("offset", (long) page * size)
			.query(TreasuryMovements::row).list();
		return new PageResponse<>(items, page, size, total, (int) ((total + size - 1) / size));
	}

	@Transactional(readOnly = true)
	public TreasuryDto.Movement movement(long id) {
		return jdbc.sql(MOVEMENT_SELECT + " WHERE m.company_id = :company AND m.id = :id")
			.param("company", CompanyScope.current().companyId()).param("id", id)
			.query(TreasuryMovements::row).optional().orElseThrow(Errors::notFound);
	}

	static TreasuryDto.Movement row(ResultSet rs, int i) throws SQLException {
		return new TreasuryDto.Movement(rs.getLong("id"), rs.getLong("treasury_account_id"), rs.getString("account_code"),
				rs.getTimestamp("movement_date").toInstant(), rs.getString("kind"), rs.getBigDecimal("amount"),
				rs.getString("label"), rs.getObject("payment_id", Long.class), rs.getString("payment_number"),
				rs.getObject("cash_session_id", Long.class), rs.getObject("reversal_of_movement_id", Long.class),
				rs.getObject("transfer_counterpart_id", Long.class), rs.getObject("created_by", Long.class));
	}

}
