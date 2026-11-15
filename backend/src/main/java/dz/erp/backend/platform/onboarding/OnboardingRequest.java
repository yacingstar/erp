package dz.erp.backend.platform.onboarding;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

import dz.erp.backend.platform.auth.LoginIdentifiers;

/**
 * The command-line options of {@code onboard-tenant}, checked and normalized.
 *
 * @param ownerPhone normalized (+213...)
 * @param ownerEmail normalized, or null
 * @param maxUsers   plan limit of active users, null = unlimited
 * @param maxDepots  plan limit of active depots (all companies), null = unlimited
 */
record OnboardingRequest(String tenantName, String companyName, String ownerName, String ownerPhone,
		String ownerEmail, LocalDate subscriptionUntil, Integer maxUsers, Integer maxDepots) {

	static final String USAGE = """
			Usage: onboard-tenant --name <tenant name> --company <company legal name>
			                      --owner-name <full name> --owner-phone <phone> [--owner-email <email>]
			                      --subscription-until <YYYY-MM-DD>
			                      [--max-users <n|unlimited>] [--max-depots <n|unlimited>]
			Options can also be written --option=value. Values with spaces must be quoted.
			Limits left out = unlimited.""";

	private static final Set<String> REQUIRED = Set.of("name", "company", "owner-name", "owner-phone",
			"subscription-until");

	private static final Set<String> OPTIONAL = Set.of("owner-email", "max-users", "max-depots");

	/** @throws IllegalArgumentException with a message for the operator */
	static OnboardingRequest parse(String[] args, LocalDate today) {
		CliOptions options = CliOptions.parse(args, union(REQUIRED, OPTIONAL));
		for (String key : REQUIRED) {
			options.require(key);
		}

		String phone = LoginIdentifiers.normalizePhone(options.require("owner-phone"))
			.orElseThrow(() -> new IllegalArgumentException(
					"invalid --owner-phone (expected e.g. 0550123456 or +213550123456)"));

		String email = options.get("owner-email").map(LoginIdentifiers::normalizeEmail).orElse(null);
		if (email != null && !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
			throw new IllegalArgumentException("invalid --owner-email");
		}

		LocalDate until = options.date("subscription-until");
		if (until.isBefore(today)) {
			throw new IllegalArgumentException("--subscription-until is in the past: " + until);
		}

		Integer maxUsers = options.has("max-users") ? options.limit("max-users").orElse(null) : null;
		Integer maxDepots = options.has("max-depots") ? options.limit("max-depots").orElse(null) : null;

		return new OnboardingRequest(options.require("name"), options.require("company"), options.require("owner-name"),
				phone, email, until, maxUsers, maxDepots);
	}

	/** "5" or "unlimited", for the printed summary. */
	static String limitText(Integer limit) {
		return Optional.ofNullable(limit).map(String::valueOf).orElse(CliOptions.UNLIMITED);
	}

	private static Set<String> union(Set<String> a, Set<String> b) {
		java.util.HashSet<String> all = new java.util.HashSet<>(a);
		all.addAll(b);
		return Set.copyOf(all);
	}

}
