package dz.erp.backend.shared.tenant;

import java.util.Optional;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * "Run this code as tenant X".
 * <p>
 * The tenant is held in a Java 25 {@link ScopedValue}: it is visible only inside the {@code runAs} / {@code callAs}
 * block, on the current thread, and disappears automatically when the block ends (normally or with an exception).
 * There is nothing to clean up, so a tenant can never stay attached to a thread reused for another request.
 * <p>
 * Every database transaction that STARTS inside the block runs
 * {@code SELECT set_config('app.tenant_id', '<id>', true)} first (see {@link TenantAwareJpaTransactionManager}),
 * so Row-Level Security shows only that tenant's rows. Outside a block, no tenant is set and RLS shows no rows.
 * <p>
 * Rules:
 * <ul>
 *   <li>Open the transaction INSIDE the block (call a {@code @Transactional} service from the block, or use a
 *       {@code TransactionTemplate} inside it). The tenant is sent to the database only when a transaction begins.</li>
 *   <li>Database access outside a transaction (auto-commit) sees no tenant, so no rows: always use a transaction.</li>
 *   <li>Code started on another thread ({@code @Async}, executors) does not inherit the tenant.</li>
 * </ul>
 * For a web request of a logged-in user, {@code CurrentUserFilter} binds the user AND its tenant
 * (through {@code CurrentUserContext}) around the rest of the request.
 */
public final class TenantContext {

	private static final ScopedValue<TenantId> CURRENT = ScopedValue.newInstance();

	private TenantContext() {
	}

	/** Runs {@code action} as {@code tenant}. */
	public static void runAs(TenantId tenant, Runnable action) {
		checkCanBind(tenant);
		ScopedValue.where(CURRENT, tenant).run(action);
	}

	/** Runs {@code action} as {@code tenant} and returns its result. Checked exceptions of the action pass through. */
	public static <T, X extends Throwable> T callAs(TenantId tenant, ScopedValue.CallableOp<? extends T, X> action)
			throws X {
		checkCanBind(tenant);
		return ScopedValue.where(CURRENT, tenant).call(action);
	}

	/** The current tenant, or empty outside a {@code runAs} / {@code callAs} block. */
	public static Optional<TenantId> current() {
		return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
	}

	/** The current tenant; fails if none is set. For code that must never run without a tenant. */
	public static TenantId require() {
		return current().orElseThrow(() -> new IllegalStateException("no tenant set: use TenantContext.runAs(...)"));
	}

	/**
	 * The tenant is applied when a transaction begins. Switching to another tenant while a transaction is already
	 * open would therefore NOT change the database setting: the code would think it runs as tenant B while the
	 * database still filters on tenant A (or on no tenant). Refuse it.
	 */
	private static void checkCanBind(TenantId tenant) {
		if (tenant == null) {
			throw new IllegalArgumentException("tenant must not be null");
		}
		if (TransactionSynchronizationManager.isActualTransactionActive()
				&& !tenant.equals(current().orElse(null))) {
			throw new IllegalStateException("cannot switch to tenant " + tenant.value()
					+ " inside an open transaction: start the transaction inside TenantContext.runAs(...)");
		}
	}

}
