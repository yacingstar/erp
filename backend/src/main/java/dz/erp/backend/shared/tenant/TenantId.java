package dz.erp.backend.shared.tenant;

import java.io.Serializable;

/**
 * The id of a tenant (tenant.id). A small type instead of a bare {@code long}, so a tenant id can't be mixed up
 * with a company id or a user id by mistake.
 * <p>
 * Serializable: it is part of the logged-in user ({@code CurrentUser}) stored in the HTTP session.
 */
public record TenantId(long value) implements Serializable {

	public TenantId {
		if (value <= 0) {
			throw new IllegalArgumentException("tenant id must be > 0, got " + value);
		}
	}

	public static TenantId of(long value) {
		return new TenantId(value);
	}

}
