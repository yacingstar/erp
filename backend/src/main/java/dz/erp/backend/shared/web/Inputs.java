package dz.erp.backend.shared.web;

/**
 * Normalizes text typed by users, in ONE way for the whole app: trimmed, and empty = absent (null).
 * Request records call it in their compact constructor, so " ABC " and "" never reach the database.
 */
public final class Inputs {

	private Inputs() {
	}

	/** Trimmed text, or null when null / blank (spaces and non-breaking spaces count as blank). */
	public static String clean(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip().replace(' ', ' ').strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

}
