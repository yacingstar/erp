package dz.erp.backend.platform.auth;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Phone numbers and emails are the login. They are stored in ONE normal form, and what the user types is put in
 * the same form before the lookup, so "0550 12 34 56", "00213550123456" and "+213 550-12-34-56" are the same login.
 * <ul>
 *   <li>phone: international E.164 form, Algeria by default: {@code +213550123456};</li>
 *   <li>email: trimmed and lower case (the column is citext anyway).</li>
 * </ul>
 */
public final class LoginIdentifiers {

	private static final Pattern PHONE_SEPARATORS = Pattern.compile("[\\s.\\-()/]");

	/** E.164: '+', then 8 to 15 digits, not starting with 0. */
	private static final Pattern E164 = Pattern.compile("\\+[1-9]\\d{7,14}");

	private static final String ALGERIA = "+213";

	private LoginIdentifiers() {
	}

	/** What the user typed in the login field → the form stored in app_user (phone or email). */
	public static String normalizeLogin(String raw) {
		if (raw == null) {
			return "";
		}
		String trimmed = raw.strip();
		if (trimmed.contains("@")) {
			return normalizeEmail(trimmed);
		}
		return normalizePhone(trimmed).orElse(trimmed);
	}

	public static String normalizeEmail(String raw) {
		return raw.strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * {@code 0550123456} → {@code +213550123456}; {@code 00213...} / {@code 213...} → {@code +213...};
	 * {@code +33...} stays. Empty if the result is not a valid international number.
	 */
	public static Optional<String> normalizePhone(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String phone = PHONE_SEPARATORS.matcher(raw.strip()).replaceAll("");
		if (phone.startsWith("00")) {
			phone = "+" + phone.substring(2);
		}
		else if (phone.startsWith("213")) {
			phone = "+" + phone;
		}
		else if (phone.startsWith("0")) {
			phone = ALGERIA + phone.substring(1);              // national Algerian number
		}
		return E164.matcher(phone).matches() ? Optional.of(phone) : Optional.empty();
	}

}
