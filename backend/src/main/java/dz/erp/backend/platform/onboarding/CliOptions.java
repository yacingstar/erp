package dz.erp.backend.platform.onboarding;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The {@code --option value} / {@code --option=value} arguments of the platform commands, checked against the
 * options the command knows. Every problem is an {@link IllegalArgumentException} with a message for the operator
 * (the command then exits with code 2).
 */
final class CliOptions {

	/** The value of a limit option that means "no limit" (stored as NULL). */
	static final String UNLIMITED = "unlimited";

	private final Map<String, String> values;

	private CliOptions(Map<String, String> values) {
		this.values = values;
	}

	static CliOptions parse(String[] args, Set<String> known) {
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
			if (!known.contains(key)) {
				throw new IllegalArgumentException("unknown option --" + key);
			}
			if (options.put(key, value.strip()) != null) {
				throw new IllegalArgumentException("option --" + key + " given twice");
			}
		}
		return new CliOptions(options);
	}

	boolean has(String key) {
		return values.containsKey(key);
	}

	/** The value, or empty when the option was not given (an empty value counts as not given). */
	Optional<String> get(String key) {
		return Optional.ofNullable(values.get(key)).filter(v -> !v.isEmpty());
	}

	String require(String key) {
		return get(key).orElseThrow(() -> new IllegalArgumentException("missing option --" + key));
	}

	LocalDate date(String key) {
		String value = require(key);
		try {
			return LocalDate.parse(value);
		}
		catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("invalid --" + key + " (expected YYYY-MM-DD)");
		}
	}

	/**
	 * A plan limit: a whole number > 0, or {@value #UNLIMITED} (= NULL). Empty Optional inside = unlimited.
	 * Only call it when the option was given ({@link #has}).
	 */
	Optional<Integer> limit(String key) {
		String value = require(key);
		if (UNLIMITED.equalsIgnoreCase(value)) {
			return Optional.empty();
		}
		try {
			int limit = Integer.parseInt(value);
			if (limit <= 0) {
				throw new NumberFormatException();
			}
			return Optional.of(limit);
		}
		catch (NumberFormatException ex) {
			throw new IllegalArgumentException("invalid --" + key + " (expected a number > 0, or " + UNLIMITED + ")");
		}
	}

}
