package dz.erp.backend.platform.plan;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET /api/settings/plan   → {plan, users: {current, max}, depots: {current, max}}  (max null = unlimited)
 *                                               platform.users.manage or platform.settings.edit
 * </pre>
 */
@RestController
class PlanController {

	private final PlanLimits limits;

	PlanController(PlanLimits limits) {
		this.limits = limits;
	}

	@GetMapping("/api/settings/plan")
	@PreAuthorize("hasAuthority('platform.users.manage') or hasAuthority('platform.settings.edit')")
	PlanLimits.PlanUsage usage() {
		return limits.usage();
	}

}
