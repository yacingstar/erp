package dz.erp.backend.platform.auth;

import java.security.SecureRandom;

/**
 * Random passwords given to a person once (owner at onboarding, a user created or reset by a manager). They are
 * read on a screen and typed by hand, so the alphabet has no look-alike characters (no 0/O, 1/l/I). 12 characters
 * of a 56-letter alphabet ≈ 69 bits: far beyond guessing, with the 5-try lockout on top.
 */
public final class TemporaryPasswords {

	private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

	public static final int LENGTH = 12;

	private static final SecureRandom RANDOM = new SecureRandom();

	private TemporaryPasswords() {
	}

	public static String generate() {
		StringBuilder password = new StringBuilder(LENGTH);
		for (int i = 0; i < LENGTH; i++) {
			password.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return password.toString();
	}

}
