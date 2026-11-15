package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * <p>
 * Cancel (prompt 21, treasury.edit, reason required): an EXPENSE / OTHER_IN / OTHER_OUT gets its exact reversal; a
 * transfer gets the reversal of BOTH legs. Payments are cancelled through their payment, the cash adjustments of a
 * session and reversal rows never (NOT_CANCELLABLE). A movement of a cash box can only be cancelled while the
 * session it belongs to is still open (CASH_SESSION_CLOSED otherwise): its reversal goes into that same session.
 * Money going back out of a cash box is checked like any outflow (INSUFFICIENT_CASH).
 */
@Service
@Transactional
public class TreasuryMovements {

	static final String MOVEMENT_SELECT = """
			SELECT m.id, m.treasury_account_id, a.code AS account_code, m.movement_date, m.kind, m.amount, m.label,
			       m.payment_id, p.number AS payment_number, m.cash_session_id, m.reversal_of_movement_id,
			       m.transfer_counterpart_id, m.created_by,
			       EXISTS (SELECT 1 FROM treasury_movement r
			                WHERE r.company_id = m.company_id AND r.reversal_of_movement_id = m.id) AS reversed,
			       CASE WHEN EXISTS (SELECT 1 FROM cash_session cs
			                          WHERE cs.company_id = m.company_id AND cs.opening_movement_id = m.id) THEN 'OPENING'
			            WHEN EXISTS (SELECT 1 FROM cash_session cs
			                          WHERE cs.company_id = m.company_id AND cs.closing_movement_id = m.id) THEN 'CLOSING'
			       END AS adjustment
			  FROM treasury_movement m
			  JOIN treasury_account a ON a.company_id = m.company_id AND a.id = m.treasury_account_id
			  LEFT JOIN payment p ON p.company_id = m.company_id AND p.id = m.payment_id""";

	/** The kinds a user typed (payments are cancelled through their payment). */
	private static final Set<String> CANCELLABLE = Set.of(TreasuryLedger.EXPENSE, TreasuryLedger.OTHER_IN,
			TreasuryLedger.OTHER_OUT, TreasuryLedger.TRANSFER_IN, TreasuryLedger.TRANSFER_OUT);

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

	public TreasuryDto.Cancelled cancel(long id, String reason) {
		TreasuryLedger.Movement original = ledger.find(id).orElseThrow(Errors::notFound);
		TreasuryAccount account = accounts.find(original.accountId());      // 404 when the user may not see it
		TreasuryDto.Movement shown = movement(id);
		if (!CANCELLABLE.contains(original.kind()) || original.paymentId() != null || original.reversalOf() != null
				|| shown.adjustment() != null) {
			throw new ApiException(HttpStatus.CONFLICT, "NOT_CANCELLABLE", "Ce mouvement ne peut pas être annulé ici.",
					Map.of("kind", original.kind()));
		}
		List<TreasuryLedger.Movement> legs = new ArrayList<>(List.of(original));
		if (TreasuryLedger.TRANSFER_IN.equals(original.kind()) || TreasuryLedger.TRANSFER_OUT.equals(original.kind())) {
			Long other = TreasuryLedger.TRANSFER_IN.equals(original.kind()) ? shown.transferCounterpartId()
					: jdbc.sql("SELECT id FROM treasury_movement WHERE company_id = ? AND transfer_counterpart_id = ?")
						.params(CompanyScope.current().companyId(), id).query(Long.class).optional().orElse(null);
			if (other != null) {
				legs.add(ledger.find(other).orElseThrow());
			}
			legs.sort(Comparator.comparingLong(TreasuryLedger.Movement::id));
		}
		for (TreasuryLedger.Movement leg : legs) {
			if (ledger.isReversed(leg.id())) {
				throw new ApiException(HttpStatus.CONFLICT, "NOT_CANCELLABLE", "Ce mouvement est déjà annulé.",
						Map.of("movementId", leg.id()));
			}
		}
		String label = "Annulation : " + reason;
		List<TreasuryDto.Movement> written = new ArrayList<>();
		for (TreasuryLedger.Movement leg : legs) {
			TreasuryAccount legAccount = leg.accountId() == account.getId() ? account : accounts.byId(leg.accountId());
			if (legAccount.isCash()) {
				Long open = ledger.openSessionLocked(legAccount.getId()).orElse(null);
				if (open == null || !open.equals(leg.cashSessionId())) {
					throw new ApiException(HttpStatus.CONFLICT, "CASH_SESSION_CLOSED",
							"La session de caisse de ce mouvement est clôturée : il ne peut plus être annulé.",
							leg.cashSessionId() == null ? Map.of() : Map.of("sessionId", leg.cashSessionId()));
				}
			}
			written.add(movement(ledger.reverse(legAccount, leg, label).id()));
		}
		return new TreasuryDto.Cancelled(written);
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
				rs.getObject("transfer_counterpart_id", Long.class), rs.getObject("created_by", Long.class),
				rs.getBoolean("reversed"), rs.getString("adjustment"));
	}

}
