package dz.erp.backend.shared.persistence;

import dz.erp.backend.shared.web.Errors;

/**
 * Optimistic locking of the rows edited in a form (V22 {@code version} column): draft documents, products and their
 * price grid, customers, suppliers, company settings.
 * <ol>
 *   <li>the detail answered by the API carries {@code version};</li>
 *   <li>a PUT sends back the version it read; the service loads the row {@code FOR UPDATE} (so two saves of the same
 *       row run one after the other) and calls {@link #check};</li>
 *   <li>every change of the row adds 1 to its version (the entity's change methods), so the second of two users who
 *       opened the same version gets 409 STALE_VERSION instead of silently overwriting the first one's work.</li>
 * </ol>
 * Why not Hibernate's {@code @Version}: it adds 1 only when the row itself is flushed (a draft whose lines alone
 * changed would keep its version) and only at flush time, often after the answer was built. An explicit counter on a
 * locked row is exact and visible in the answer.
 */
public final class Versions {

	private Versions() {
	}

	/**
	 * @param current the row's version (read under the row lock)
	 * @param sent    the version the client read; required on a PUT (400 VALIDATION_ERROR on {@code version})
	 */
	public static void check(long current, Long sent) {
		if (sent == null) {
			throw Errors.validation("version", "obligatoire");
		}
		if (sent != current) {
			throw Errors.staleVersion(current);
		}
	}

}
