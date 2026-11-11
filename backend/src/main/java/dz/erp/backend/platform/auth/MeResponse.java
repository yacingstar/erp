package dz.erp.backend.platform.auth;

import java.time.LocalDate;
import java.util.List;

/**
 * Answer of GET /api/auth/me (and of login / select-company): who is logged in, where, and what they may do.
 *
 * @param currentCompany null until a company is selected
 * @param companies      companies the user may switch to
 * @param depots         depots of the current company the user may work in (empty without a company)
 * @param permissions    permission codes for the current company, sorted (empty without a company)
 */
record MeResponse(User user, Tenant tenant, Company currentCompany, List<Company> companies, List<Depot> depots,
		List<String> permissions) {

	record User(long id, String fullName, String phone, String email, String language, boolean owner) {
	}

	record Tenant(long id, String name, LocalDate subscriptionEndsOn) {
	}

	record Company(long id, String legalName, String tradeName, String currency) {
	}

	record Depot(long id, String code, String name) {
	}

}
