package dz.erp.backend.shared.time;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;

import dz.erp.backend.shared.web.Errors;

/**
 * A period of business dates, both days included ({@code from} 00:00 to {@code to} 24:00, Algiers time). Reports use
 * it for document dates and, through {@link #startInstant()} / {@link #endInstant()}, for timestamps (stock moves,
 * treasury movements, cash sessions).
 */
public record Period(LocalDate from, LocalDate to) {

	/** The longest period a report accepts (a bit more than 3 years). */
	public static final int MAX_DAYS = 1_200;

	public Period {
		if (from == null || to == null) {
			throw new IllegalArgumentException("from and to are required");
		}
	}

	/**
	 * The period of a report request: missing {@code from} / {@code to} = the first / last day of the current month
	 * (Algiers); {@code to} before {@code from} or longer than {@link #MAX_DAYS} = 400 VALIDATION_FAILED.
	 */
	public static Period of(LocalDate from, LocalDate to) {
		YearMonth month = YearMonth.from(AlgeriaTime.today());
		LocalDate start = from == null ? month.atDay(1) : from;
		LocalDate end = to == null ? month.atEndOfMonth() : to;
		if (end.isBefore(start)) {
			throw Errors.validation("to", "doit être après from");
		}
		if (start.plusDays(MAX_DAYS).isBefore(end)) {
			throw Errors.validation("to", "période de " + MAX_DAYS + " jours au plus");
		}
		return new Period(start, end);
	}

	public static Period month(YearMonth month) {
		return new Period(month.atDay(1), month.atEndOfMonth());
	}

	public static Period year(int year) {
		return new Period(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
	}

	/** {@code from} at 00:00 in Algiers (included). */
	public OffsetDateTime startInstant() {
		return from.atStartOfDay(AlgeriaTime.ZONE).toOffsetDateTime();
	}

	/** The day after {@code to} at 00:00 in Algiers (excluded). */
	public OffsetDateTime endInstant() {
		return to.plusDays(1).atStartOfDay(AlgeriaTime.ZONE).toOffsetDateTime();
	}

}
