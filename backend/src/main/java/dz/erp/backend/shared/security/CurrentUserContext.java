package dz.erp.backend.shared.security;

import java.util.Optional;

import dz.erp.backend.shared.tenant.TenantContext;

/**
 * "Run this code as user X" — the same idea as {@link TenantContext}, for the logged-in user.
 * <p>
 * The user is held in a Java 25 {@link ScopedValue}: visible only inside the {@code runAs} / {@code callAs} block,
 * on the current thread, and gone automatically when the block ends (even with an exception).
 * <p>
 * Binding a user ALSO binds its tenant in {@link TenantContext}, so the two can never disagree: inside the block,
 * every transaction that starts sets {@code app.tenant_id} to the user's tenant and RLS shows only its rows.
 * <p>
 * For web requests this is done by {@code CurrentUserFilter}; code rarely needs to call it directly.
 */
public final class CurrentUserContext {

	private static final ScopedValue<CurrentUser> CURRENT = ScopedValue.newInstance();

	private CurrentUserContext() {
	}

	/** Runs {@code action} as {@code user} (and as the user's tenant). */
	public static void runAs(CurrentUser user, Runnable action) {
		requireUser(user);
		TenantContext.runAs(user.tenantId(), () -> ScopedValue.where(CURRENT, user).run(action));
	}

	/** Runs {@code action} as {@code user} (and as the user's tenant) and returns its result. */
	public static <T, X extends Throwable> T callAs(CurrentUser user, ScopedValue.CallableOp<? extends T, X> action)
			throws X {
		requireUser(user);
		return TenantContext.callAs(user.tenantId(), () -> ScopedValue.where(CURRENT, user).call(action));
	}

	/** The current user, or empty outside a block (anonymous request, background job, onboarding...). */
	public static Optional<CurrentUser> current() {
		return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
	}

	/** The current user; fails if none is set. */
	public static CurrentUser require() {
		return current().orElseThrow(() -> new IllegalStateException("no current user"));
	}

	private static void requireUser(CurrentUser user) {
		if (user == null) {
			throw new IllegalArgumentException("user must not be null");
		}
	}

}
