package dz.erp.backend.shared.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Only one transaction at a time does X for this company": a PostgreSQL transaction-level advisory lock.
 * <p>
 * Needed for rules the database can't check alone, where two users could both pass the check at the same time:
 * "barcode unique across products AND packagings", "at least one active depot", "no overlapping stamp duty
 * brackets"... The second transaction waits at {@link #lock} until the first one commits, then checks again and
 * sees its rows.
 * <p>
 * Advisory locks lock no table and no row: they are just a named lock. The name is
 * {@code hashtext('<topic>:<companyId>')}; two different names that happen to hash the same only make one wait
 * for the other, never break anything. The lock is released automatically at COMMIT / ROLLBACK.
 */
@Component
public class CompanyLocks {

	private final JdbcClient jdbc;

	CompanyLocks(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Must be called inside the transaction that does the check + the write. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(String topic, long companyId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param(topic + ":" + companyId).query().listOfRows();
	}

}
