package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and checks the cells of the rows, collecting EVERY error instead of stopping at the first one (the preview
 * must show them all). Each method returns the parsed value, or null after recording an error.
 */
final class RowChecker {

	private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

	private static final Pattern EXCEL_DAY = Pattern.compile("^[0-9]{1,7}$");

	private static final Pattern ISO_DATE = Pattern.compile("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

	private static final Pattern FR_DATE = Pattern.compile("^([0-9]{1,2})[/.-]([0-9]{1,2})[/.-]([0-9]{4})$");

	/** Excel's day 0 (its day numbers count from 30/12/1899, because of the 1900 leap-year bug). */
	private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

	private final Columns columns;

	private final List<ImportReport.RowError> errors = new ArrayList<>();

	private final Set<Integer> rowsWithErrors = new TreeSet<>();

	private ImportTable.Row row;

	RowChecker(Columns columns) {
		this.columns = columns;
	}

	/** The row the next calls are about. */
	void at(ImportTable.Row row) {
		this.row = row;
	}

	boolean rowHasErrors() {
		return rowsWithErrors.contains(row.number());
	}

	boolean hasErrors() {
		return !errors.isEmpty();
	}

	List<ImportReport.RowError> errors() {
		return errors;
	}

	int rowsWithErrors() {
		return rowsWithErrors.size();
	}

	void error(String key, String code, Map<String, Object> params) {
		String column = columns.header(key);
		errors.add(new ImportReport.RowError(row.number(), column == null ? key : column, code,
				params == null ? Map.of() : params));
		rowsWithErrors.add(row.number());
	}

	/** The cleaned text (null when empty or when the column is not in the file), with a length check. */
	String text(String key, int maxLength) {
		String value = row.cell(columns.index(key));
		if (value != null && value.length() > maxLength) {
			error(key, "TOO_LONG", Map.of("max", maxLength));
			return null;
		}
		return value;
	}

	/** Like {@link #text} but REQUIRED when empty. */
	String requiredText(String key, int maxLength) {
		String value = row.cell(columns.index(key));
		if (value == null) {
			error(key, "REQUIRED", null);
			return null;
		}
		return text(key, maxLength);
	}

	/**
	 * A decimal number: "1234,56", "1234.56", "1 234,56", "1.234,56" and "1,234.56" are all accepted (when both
	 * "." and "," appear, the last one is the decimal separator).
	 *
	 * @param min       smallest allowed value (included)
	 * @param strictMin true = the value must be strictly above {@code min}
	 */
	BigDecimal decimal(String key, BigDecimal min, boolean strictMin, int maxScale, int maxIntegerDigits) {
		String value = row.cell(columns.index(key));
		if (value == null) {
			return null;
		}
		BigDecimal number = parseDecimal(value);
		if (number == null) {
			error(key, "INVALID_NUMBER", Map.of("value", value));
			return null;
		}
		int comparison = number.compareTo(min);
		if (comparison < 0 || (strictMin && comparison == 0)) {
			error(key, "OUT_OF_RANGE", Map.of("value", value, "min", min, "minIncluded", !strictMin));
			return null;
		}
		BigDecimal normalized = number.stripTrailingZeros();
		if (Math.max(normalized.scale(), 0) > maxScale) {
			error(key, "TOO_MANY_DECIMALS", Map.of("value", value, "max", maxScale));
			return null;
		}
		if (normalized.precision() - normalized.scale() > maxIntegerDigits) {
			error(key, "OUT_OF_RANGE", Map.of("value", value));
			return null;
		}
		return number.setScale(Math.max(normalized.scale(), 0));
	}

	/**
	 * A date: "31/12/2025", "31-12-2025", "2025-12-31", or an Excel date cell (read as its day number, e.g. 46022).
	 * Empty = null.
	 */
	LocalDate date(String key) {
		String value = row.cell(columns.index(key));
		if (value == null) {
			return null;
		}
		LocalDate date = parseDate(value);
		if (date == null) {
			error(key, "INVALID_DATE", Map.of("value", value));
		}
		return date;
	}

	static LocalDate parseDate(String raw) {
		String text = raw.strip();
		try {
			if (EXCEL_DAY.matcher(text).matches()) {
				long day = Long.parseLong(text);
				return day >= 1 && day <= 2958465 ? EXCEL_EPOCH.plusDays(day) : null;   // up to 31/12/9999
			}
			if (ISO_DATE.matcher(text).matches()) {
				return LocalDate.parse(text);
			}
			Matcher m = FR_DATE.matcher(text);
			if (m.matches()) {
				return LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)),
						Integer.parseInt(m.group(1)));
			}
		}
		catch (DateTimeException | NumberFormatException ex) {
			return null;
		}
		return null;
	}

	/** A whole number >= 0, at most {@code max}. */
	Integer wholeNumber(String key, int max) {
		BigDecimal number = decimal(key, BigDecimal.ZERO, false, 0, 9);
		if (number == null) {
			return null;
		}
		if (number.intValue() > max) {
			error(key, "OUT_OF_RANGE", Map.of("value", number, "max", max));
			return null;
		}
		return number.intValue();
	}

	/** oui / non (also o, n, vrai, faux, true, false, yes, no, 1, 0, x = oui). */
	Boolean yesNo(String key) {
		String value = row.cell(columns.index(key));
		if (value == null) {
			return null;
		}
		return switch (value.toLowerCase(Locale.ROOT)) {
			case "oui", "o", "vrai", "true", "yes", "y", "1", "x", "نعم" -> true;
			case "non", "n", "faux", "false", "no", "0", "لا" -> false;
			default -> {
				error(key, "INVALID_VALUE", Map.of("value", value, "allowed", List.of("oui", "non")));
				yield null;
			}
		};
	}

	/** One of {@code allowed} (ignoring case), returned in the allowed spelling. */
	String oneOf(String key, List<String> allowed) {
		String value = row.cell(columns.index(key));
		if (value == null) {
			return null;
		}
		for (String option : allowed) {
			if (option.equalsIgnoreCase(value)) {
				return option;
			}
		}
		error(key, "INVALID_VALUE", Map.of("value", value, "allowed", allowed));
		return null;
	}

	String email(String key, int maxLength) {
		String value = text(key, maxLength);
		if (value != null && !EMAIL.matcher(value).matches()) {
			error(key, "INVALID_EMAIL", Map.of("value", value));
			return null;
		}
		return value;
	}

	static Map<String, Object> params(Object... keyValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	static BigDecimal parseDecimal(String raw) {
		String text = raw.replace(" ", "").replace(" ", "").replace(" ", "");
		int lastDot = text.lastIndexOf('.');
		int lastComma = text.lastIndexOf(',');
		if (lastDot >= 0 && lastComma >= 0) {
			char decimal = lastDot > lastComma ? '.' : ',';
			char grouping = decimal == '.' ? ',' : '.';
			text = text.replace(String.valueOf(grouping), "").replace(decimal, '.');
		}
		else if (lastComma >= 0) {
			text = text.replace(',', '.');
		}
		try {
			return new BigDecimal(text);
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

}
