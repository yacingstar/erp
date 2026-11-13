package dz.erp.backend.shared.security;

import dz.erp.backend.shared.tenant.TenantId;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/**
 * The tenant + company the current request works in, taken from the logged-in user ({@link CurrentUser}).
 * <p>
 * RULE: tenant_id and company_id are NEVER read from a request body or a URL. They always come from here.
 * Row-Level Security only separates TENANTS; one tenant can have several companies, so every query and every
 * lookup by id must also filter by {@link #companyId()} (the app's job, see CompanyScopedRepository).
 */
public record CompanyScope(TenantId tenantId, long companyId) {

	/** The scope of the logged-in user; 403 COMPANY_REQUIRED if the user has not picked a company yet. */
	public static CompanyScope current() {
		CurrentUser user = CurrentUserContext.require();
		if (user.companyId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "COMPANY_REQUIRED", "Choisissez d'abord une société.");
		}
		return new CompanyScope(user.tenantId(), user.companyId());
	}

}
