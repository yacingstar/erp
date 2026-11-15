package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The treasury ledger: the ONLY code that writes treasury_movement (BLUEPRINT Group 6, insert-only: a trigger blocks
 * UPDATE / DELETE, corrections are reversal rows). Every write runs inside the caller's transaction
 * ({@code MANDATORY}): the payment, the cash-session link and the movement are committed together or not at all.
 * <p>
 * Signs: + money in (PAYMENT_IN, TRANSFER_IN, OTHER_IN), - money out (PAYMENT_OUT, TRANSFER_OUT, EXPENSE, OTHER_OUT); a
 * reversal has the opposite sign of the row it cancels (database CHECK + trigger).
 * <p>
 * Cash boxes: a movement on a CASH account must be made during an OPEN cash session of that account and points to it
 * ({@code cash_session_id}), else 409 NO_OPEN_CASH_SESSION. The session row is read with {@code FOR SHARE}: several
 * movements can be written at the same time, but closing the session ({@code FOR UPDATE}) waits for them, so the
 * expected amount computed at closing never misses one; a movement that waited for a closing finds the session closed.
 * <p>
 * A cash box holds real cash (prompt 21): its balance never goes below 0. Every movement that takes money OUT of a
 * CASH account (expense, other out, transfer out, payment out, the reversal of money received) is refused with 409
 * INSUFFICIENT_CASH when the balance is smaller; the account row is locked ({@code FOR NO KEY UPDATE}) while the
 * balance is read, so two outflows of the same box are checked one after the other. The cash adjustments of a
 * session ({@link #postAdjustment}) are not checked: they bring the balance to the cash counted (always >= 0).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class TreasuryLedger {

	public static final String PAYMENT_IN = "PAYMENT_IN";

	public static final String PAYMENT_OUT = "PAYMENT_OUT";

	public static final String TRANSFER_IN = "TRANSFER_IN";

	public static final String TRANSFER_OUT = "TRANSFER_OUT";

	public static final String EXPENSE = "EXPENSE";

	public static final String OTHER_IN = "OTHER_IN";

	public static final String OTHER_OUT = "OTHER_OUT";

	/** A movement as written. */
	public record Movement(long id, long accountId, String kind, BigDecimal amount, Long paymentId, Long cashSessionId,
			Long reversalOf) {
	}

	private final JdbcClient jdbc;

	TreasuryLedger(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Writes one movement on an active account of the current company.
	 *
	 * @param signedAmount + in / - out (the database checks the sign against the kind)
	 * @param paymentId    PAYMENT_IN / PAYMENT_OUT: the payment (required), else null
	 * @param counterpartId the other leg of an account-to-account transfer (set on the second leg), else null
	 * @throws ApiException 409 NO_OPEN_CASH_SESSION for a CASH account without an open session
	 */
	public Movement post(TreasuryAccount account, String kind, BigDecimal signedAmount, Long paymentId, String label,
			Long counterpartId) {
		return insert(account, kind, signedAmount, paymentId, label, null, counterpartId, true);
	}

	/**
	 * A cash adjustment ("Écart de caisse") of a cash session: OTHER_IN when positive, OTHER_OUT when negative, in the
	 * open session of the box. Never refused for insufficient cash (it sets the balance to the cash counted).
	 */
	public Movement postAdjustment(TreasuryAccount account, BigDecimal signedAmount, String label) {
		return insert(account, signedAmount.signum() > 0 ? OTHER_IN : OTHER_OUT, signedAmount, null, label, null, null,
				false);
	}

	/**
	 * The exact reversal of one movement (same account and kind, opposite amount), in the open session of a cash box;
	 * money going back out of a cash box is checked like any outflow (INSUFFICIENT_CASH).
	 */
	public Movement reverse(TreasuryAccount account, Movement original, String label) {
		return insert(account, original.kind(), original.amount().negate(), original.paymentId(), label, original.id(),
				null, true);
	}

	/** One movement of the current company (any account), or empty. */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public Optional<Movement> find(long id) {
		return jdbc.sql("""
				SELECT id, treasury_account_id, kind, amount, payment_id, cash_session_id, reversal_of_movement_id
				  FROM treasury_movement WHERE company_id = ? AND id = ?""")
			.params(CompanyScope.current().companyId(), id)
			.query((rs, i) -> new Movement(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4),
					rs.getObject(5, Long.class), rs.getObject(6, Long.class), rs.getObject(7, Long.class)))
			.optional();
	}

	/** True when the movement already has its reversal row. */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public boolean isReversed(long movementId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM treasury_movement WHERE company_id = ? AND reversal_of_movement_id = ?)")
			.params(CompanyScope.current().companyId(), movementId)
			.query(Boolean.class)
			.single();
	}

	/**
	 * Cancels every movement of the payment that is not reversed yet (cancel of a payment, bounce of a cleared cheque):
	 * one reversal row each, same account and kind, opposite amount. A cash box reversal goes into the session open
	 * NOW (the money leaves / comes back today), else 409 NO_OPEN_CASH_SESSION.
	 *
	 * @return the reversal rows (empty when no money had moved, e.g. a cheque still in hand)
	 */
	public List<Movement> reversePayment(long paymentId, String label, java.util.function.LongFunction<TreasuryAccount> accounts) {
		List<Movement> originals = jdbc.sql("""
				SELECT m.id, m.treasury_account_id, m.kind, m.amount, m.payment_id, m.cash_session_id,
				       m.reversal_of_movement_id
				  FROM treasury_movement m
				 WHERE m.company_id = :company AND m.payment_id = :payment AND m.reversal_of_movement_id IS NULL
				   AND NOT EXISTS (SELECT 1 FROM treasury_movement r WHERE r.reversal_of_movement_id = m.id)
				 ORDER BY m.id""")
			.param("company", CompanyScope.current().companyId())
			.param("payment", paymentId)
			.query((rs, i) -> new Movement(rs.getLong("id"), rs.getLong("treasury_account_id"), rs.getString("kind"),
					rs.getBigDecimal("amount"), rs.getObject("payment_id", Long.class),
					rs.getObject("cash_session_id", Long.class), rs.getObject("reversal_of_movement_id", Long.class)))
			.list();
		List<Movement> written = new ArrayList<>();
		for (Movement original : originals) {
			written.add(insert(accounts.apply(original.accountId()), original.kind(), original.amount().negate(),
					paymentId, label, original.id(), null, true));
		}
		return written;
	}

	/** The account's balance = the sum of its movements (BLUEPRINT: never stored). */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public BigDecimal balance(long accountId) {
		return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM treasury_movement WHERE company_id = ? AND treasury_account_id = ?")
			.params(CompanyScope.current().companyId(), accountId)
			.query(BigDecimal.class)
			.single();
	}

	/** The open session of a cash box, locked FOR SHARE (see the class comment); empty if none. */
	public Optional<Long> openSessionLocked(long accountId) {
		return jdbc.sql("""
				SELECT id FROM cash_session
				 WHERE company_id = ? AND treasury_account_id = ? AND status = 'OPEN'
				   FOR SHARE""")
			.params(CompanyScope.current().companyId(), accountId)
			.query(Long.class)
			.optional();
	}

	/** 409 NO_OPEN_CASH_SESSION for this cash box. */
	public static ApiException noOpenSession(TreasuryAccount account) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("treasuryAccountId", account.getId());
		details.put("accountCode", account.getCode());
		if (account.getDepotId() != null) {
			details.put("depotId", account.getDepotId());
		}
		return new ApiException(HttpStatus.CONFLICT, "NO_OPEN_CASH_SESSION",
				"Aucune session de caisse ouverte sur " + account.getCode() + " : ouvrez la caisse d'abord.", details);
	}

	/** 409 INSUFFICIENT_CASH: the cash box does not hold the amount asked. */
	public static ApiException insufficientCash(TreasuryAccount account, BigDecimal balance, BigDecimal requested) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("treasuryAccountId", account.getId());
		details.put("accountCode", account.getCode());
		details.put("balance", balance);
		details.put("requested", requested);
		return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_CASH", "La caisse " + account.getCode()
				+ " ne contient que " + balance.toPlainString() + " : impossible de sortir " + requested.toPlainString()
				+ ".", details);
	}

	private Movement insert(TreasuryAccount account, String kind, BigDecimal signedAmount, Long paymentId,
			String label, Long reversalOf, Long counterpartId, boolean checkCash) {
		Long sessionId = null;
		if (account.isCash()) {
			sessionId = openSessionLocked(account.getId()).orElseThrow(() -> noOpenSession(account));
			if (checkCash && signedAmount.signum() < 0) {
				requireCash(account, signedAmount.negate());
			}
		}
		CompanyScope scope = CompanyScope.current();
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		long id = jdbc.sql("""
				INSERT INTO treasury_movement (tenant_id, company_id, treasury_account_id, kind, amount, payment_id, label,
				                               reversal_of_movement_id, cash_session_id, transfer_counterpart_id,
				                               created_by)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				RETURNING id""")
			.params(scope.tenantId().value(), scope.companyId(), account.getId(), kind, signedAmount, paymentId, label,
					reversalOf, sessionId, counterpartId, userId)
			.query(Long.class)
			.single();
		return new Movement(id, account.getId(), kind, signedAmount, paymentId, sessionId, reversalOf);
	}

	/** The cash box holds at least {@code amount} (account row locked, see the class comment). */
	private void requireCash(TreasuryAccount account, BigDecimal amount) {
		jdbc.sql("SELECT id FROM treasury_account WHERE company_id = ? AND id = ? FOR NO KEY UPDATE")
			.params(CompanyScope.current().companyId(), account.getId())
			.query(Long.class)
			.single();
		BigDecimal balance = balance(account.getId());
		if (balance.compareTo(amount) < 0) {
			throw insufficientCash(account, balance, amount);
		}
	}

}
