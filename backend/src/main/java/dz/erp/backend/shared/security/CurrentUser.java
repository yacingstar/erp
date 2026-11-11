package dz.erp.backend.shared.security;

import java.io.Serializable;
import java.security.Principal;
import java.util.Optional;
import java.util.Set;

import dz.erp.backend.shared.tenant.TenantId;

/**
 * The logged-in user of the current request.
 * <p>
 * Built at login (and again when the user switches company), stored in the HTTP session as the principal of the
 * Spring Security authentication, and bound for the whole request by {@code CurrentUserFilter}
 * (read it with {@link CurrentUserContext#current()}).
 *
 * @param userId      app_user.id
 * @param tenantId    the user's tenant
 * @param companyId   the company the user works in now; {@code null} until the user has picked one
 * @param depotIds    depots of the current company the user may work in (empty without a company)
 * @param permissions permission codes for the current company (e.g. {@code "sales.create"}), also the Spring
 *                    Security authorities; empty without a company
 * @param isOwner     the tenant owner: every permission in every company of the tenant
 */
public record CurrentUser(long userId, TenantId tenantId, Long companyId, Set<Long> depotIds, Set<String> permissions,
		boolean isOwner) implements Principal, Serializable {

	public CurrentUser {
		if (userId <= 0) {
			throw new IllegalArgumentException("user id must be > 0, got " + userId);
		}
		if (tenantId == null) {
			throw new IllegalArgumentException("tenant must not be null");
		}
		depotIds = depotIds == null ? Set.of() : Set.copyOf(depotIds);          // immutable (and serializable)
		permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
	}

	/** A user who has not picked a company yet: no company, no depot, no permission. */
	public static CurrentUser withoutCompany(long userId, TenantId tenantId, boolean isOwner) {
		return new CurrentUser(userId, tenantId, null, Set.of(), Set.of(), isOwner);
	}

	public Optional<Long> company() {
		return Optional.ofNullable(companyId);
	}

	public boolean hasPermission(String code) {
		return permissions.contains(code);
	}

	public boolean canUseDepot(long depotId) {
		return depotIds.contains(depotId);
	}

	/**
	 * The name Spring Security and Spring Session use for this principal (stored in spring_session.principal_name,
	 * max 100 characters): the user id. It lets us find all sessions of one user later.
	 */
	@Override
	public String getName() {
		return Long.toString(userId);
	}

}
