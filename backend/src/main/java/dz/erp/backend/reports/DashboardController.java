package dz.erp.backend.reports;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/dashboard: the tiles of the home page in one call. No permission of its own: every tile is there only
 * with ITS permission (see {@link Dashboard}); a user without any of them gets an answer with every tile null. A
 * company must be chosen (403 COMPANY_REQUIRED otherwise).
 */
@RestController
class DashboardController {

	private final Dashboard dashboard;

	DashboardController(Dashboard dashboard) {
		this.dashboard = dashboard;
	}

	@GetMapping("/api/dashboard")
	@PreAuthorize("isAuthenticated()")
	Dashboard.View dashboard() {
		CompanyScope.current();
		return dashboard.view();
	}

}
