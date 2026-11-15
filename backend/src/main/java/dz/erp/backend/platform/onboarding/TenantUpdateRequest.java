package dz.erp.backend.platform.onboarding;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

/**
 * The options of {@code update-tenant}, checked. Each field is "not given" (null) or the new value; for the limits,
 * a given {@code Optional.empty()} means "set to unlimited".
 *
 * @param status ACTIVE or SUSPENDED (CLOSED exists in the database but is not a CLI choice)
 */
record TenantUpdateRequest(long tenantId, LocalDate subscriptionUntil, String status, String plan,
		Optional<Integer> maxUsers, Optional<Integer> maxDepots) {

	static final String USAGE = """
			Usage: update-tenant --tenant-id <id> [--subscription-until <YYYY-MM-DD>] [--status ACTIVE|SUSPENDED]
			                     [--max-users <n|unlimited>] [--max-depots <n|unlimited>] [--plan <plan name>]
			At least one change is required. Options can also be written --option=value.""";

	private static final Set<String> KNOWN = Set.of("tenant-id", "subscription-until", "status", "plan", "max-users",
			"max-depots");

	private static final Set<String> STATUSES = Set.of("ACTIVE", "SUSPENDED");

	/** @throws IllegalArgumentException with a message for the operator */
	static TenantUpdateRequest parse(String[] args) {
		CliOptions options = CliOptions.parse(args, KNOWN);
		long tenantId;
		try {
			tenantId = Long.parseLong(options.require("tenant-id"));
		}
		catch (NumberFormatException ex) {
			throw new IllegalArgumentException("invalid --tenant-id (expected a number)");
		}
		if (tenantId <= 0) {
			throw new IllegalArgumentException("invalid --tenant-id (expected a number > 0)");
		}
		LocalDate until = options.has("subscription-until") ? options.date("subscription-until") : null;
		String status = options.has("status") ? options.require("status").toUpperCase(java.util.Locale.ROOT) : null;
		if (status != null && !STATUSES.contains(status)) {
			throw new IllegalArgumentException("invalid --status (expected ACTIVE or SUSPENDED)");
		}
		String plan = options.has("plan") ? options.require("plan") : null;
		Optional<Integer> maxUsers = options.has("max-users") ? options.limit("max-users") : null;
		Optional<Integer> maxDepots = options.has("max-depots") ? options.limit("max-depots") : null;
		if (until == null && status == null && plan == null && maxUsers == null && maxDepots == null) {
			throw new IllegalArgumentException("nothing to change: give at least one of --subscription-until, "
					+ "--status, --max-users, --max-depots, --plan");
		}
		return new TenantUpdateRequest(tenantId, until, status, plan, maxUsers, maxDepots);
	}

}
