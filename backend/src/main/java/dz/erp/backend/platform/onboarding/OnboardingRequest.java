package dz.erp.backend.platform.onboarding;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.platform.auth.LoginIdentifiers;

/**
 * The command-line options of {@code onboard-tenant}, checked and normalized.
 *
 * @param ownerPhone normalized (+213...)
 * @param ownerEmail normalized, or null
 */
record OnboardingRequest(String tenantName, String companyName, String ownerName, String ownerPhone,
		String ownerEmail, LocalDate subscriptionUntil) {

	static final String USAGE = """
			Usage: onboard-tenant --name <tenant name> --company <company legal name>
			                      --owner-name <full name> --owner-phone <phone> [--owner-email <email>]
			                      --subscription-until <YYYY-MM-DD>
			Options can also be written --option=value. Values with spaces must be quoted.""";

	private static final Set<String> REQUIRED = Set.of("name", "company", "owner-name", "owner-phone",
			"subscription-until");

	private static final Set<String> OPTIONAL = Set.of("owner-email");

	/** @throws IllegalArgumentException with a message for the operator */
	static OnboardingRequest parse(String[] args, LocalDate today) {
		Map<String, String> options = new LinkedHashMap<>();
		for (int i = 0; i < args.length; i++) {
			String arg = args[i];
			if (!arg.startsWith("--") || arg.length() == 2) {
				throw new IllegalArgumentException("unexpected argument: " + arg);
			}
			String key;
			String value;
			int equals = arg.indexOf('=');
			if (equals > 0) {
				key = arg.substring(2, equals);
				value = arg.substring(equals + 1);
			}
			else {
				key = arg.substring(2);
				if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
					throw new IllegalArgumentException("missing value for --" + key);
				}
				value = args[++i];
			}
			if (!REQUIRED.contains(key) && !OPTIONAL.contains(key)) {
				throw new IllegalArgumentException("unknown option --" + key);
			}
			if (options.put(key, value.strip()) != null) {
				throw new IllegalArgumentException("option --" + key + " given twice");
			}
		}
		for (String key : REQUIRED) {
			if (options.getOrDefault(key, "").isEmpty()) {
				throw new IllegalArgumentException("missing option --" + key);
			}
		}

		String phone = LoginIdentifiers.normalizePhone(options.get("owner-phone"))
			.orElseThrow(() -> new IllegalArgumentException(
					"invalid --owner-phone (expected e.g. 0550123456 or +213550123456)"));

		String email = options.get("owner-email");
		if (email != null && !email.isEmpty()) {
			email = LoginIdentifiers.normalizeEmail(email);
			if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
				throw new IllegalArgumentException("invalid --owner-email");
			}
		}
		else {
			email = null;
		}

		LocalDate until;
		try {
			until = LocalDate.parse(options.get("subscription-until"));
		}
		catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("invalid --subscription-until (expected YYYY-MM-DD)");
		}
		if (until.isBefore(today)) {
			throw new IllegalArgumentException("--subscription-until is in the past: " + until);
		}

		return new OnboardingRequest(options.get("name"), options.get("company"), options.get("owner-name"), phone,
				email, until);
	}

}
