package dz.erp.backend.shared.persistence;

import java.util.Locale;

import dz.erp.backend.shared.web.Errors;

/**
 * Which rows a list shows, from the query parameter {@code status}: {@code active} (default), {@code archived} or
 * {@code all}.
 */
public enum ArchiveFilter {

	ACTIVE, ARCHIVED, ALL;

	/** null / blank = ACTIVE (archived rows are hidden by default); unknown value = 400 VALIDATION_ERROR. */
	public static ArchiveFilter parse(String value) {
		if (value == null || value.isBlank()) {
			return ACTIVE;
		}
		try {
			return valueOf(value.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw Errors.validation("status", "valeurs possibles : active, archived, all");
		}
	}

	public boolean accepts(boolean active) {
		return switch (this) {
			case ACTIVE -> active;
			case ARCHIVED -> !active;
			case ALL -> true;
		};
	}

}
