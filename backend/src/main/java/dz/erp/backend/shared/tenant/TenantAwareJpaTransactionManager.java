package dz.erp.backend.shared.tenant;

import java.sql.PreparedStatement;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityTransaction;
import org.hibernate.Session;

import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The application's transaction manager: Spring's normal {@link JpaTransactionManager} plus one step.
 * <p>
 * Right after a NEW transaction has begun, if a tenant is set in {@link TenantContext}, it runs
 * {@code SELECT set_config('app.tenant_id', '<id>', true)} on the transaction's own JDBC connection.
 * {@code true} = transaction-local: PostgreSQL forgets the value at COMMIT / ROLLBACK, so the connection goes
 * back to the pool without any tenant. If no tenant is set, nothing is sent and RLS shows no rows.
 * <p>
 * JPA and JdbcClient: JpaTransactionManager binds the transaction's JDBC connection to the DataSource, and
 * JdbcClient / JdbcTemplate reuse that bound connection. So one {@code set_config} covers both.
 * <p>
 * Called only for transactions that really start (REQUIRED with no outer transaction, REQUIRES_NEW, ...). A method
 * that joins an existing transaction keeps that transaction's tenant ({@link TenantContext} refuses to switch
 * tenant inside an open transaction).
 */
public class TenantAwareJpaTransactionManager extends JpaTransactionManager {

	static final String SET_TENANT_SQL = "SELECT set_config('app.tenant_id', ?, true)";

	@Override
	protected void doBegin(Object transaction, TransactionDefinition definition) {
		super.doBegin(transaction, definition);

		TenantId tenant = TenantContext.current().orElse(null);
		if (tenant == null) {
			return;                                   // no tenant: nothing set, RLS shows no rows
		}
		try {
			applyTenant(boundEntityManager(), tenant);
		}
		catch (RuntimeException | Error ex) {
			// super.doBegin already opened the transaction and bound it to this thread. If we just threw, Spring
			// would never clean it up (the caller never gets a TransactionStatus to commit / roll back), and the
			// thread would keep a half-open transaction. So undo the begin before failing.
			abortBegin(transaction);
			throw new CannotCreateTransactionException(
					"could not set app.tenant_id for tenant " + tenant.value(), ex);
		}
	}

	private EntityManager boundEntityManager() {
		EntityManagerHolder holder = (EntityManagerHolder) TransactionSynchronizationManager
			.getResource(obtainEntityManagerFactory());
		if (holder == null) {
			throw new IllegalStateException("no EntityManager bound after transaction begin");
		}
		return holder.getEntityManager();
	}

	/** Runs set_config on the exact JDBC connection that holds this transaction. */
	private static void applyTenant(EntityManager em, TenantId tenant) {
		em.unwrap(Session.class).doWork(connection -> {
			try (PreparedStatement statement = connection.prepareStatement(SET_TENANT_SQL)) {
				statement.setString(1, Long.toString(tenant.value()));
				statement.execute();
			}
		});
	}

	private void abortBegin(Object transaction) {
		try {
			EntityTransaction tx = boundEntityManager().getTransaction();
			if (tx.isActive()) {
				tx.rollback();
			}
		}
		catch (RuntimeException rollbackEx) {
			logger.warn("rollback after failed tenant setup failed", rollbackEx);
		}
		finally {
			doCleanupAfterCompletion(transaction);    // unbinds the EntityManager + connection, closes them
		}
	}

}
