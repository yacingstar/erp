package dz.erp.backend.printing.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Numbers and dates as printed, the same in every language (Latin digits): amounts "1 234,56" (no-break space for
 * thousands, comma for decimals), unit prices with 2 to 4 decimals, quantities without useless zeros ("12", "1,5"),
 * percentages "19" / "2,5", dates "14/11/2026". Templates call {@code f.amount(x)} etc.; null prints as "".
 */
public final class PrintFormat {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

	private static final DecimalFormatSymbols SYMBOLS = symbols();

	public String amount(BigDecimal value) {
		return value == null ? "" : format(value.setScale(2, RoundingMode.HALF_UP), "#,##0.00");
	}

	/** Unit prices are stored with 4 decimals: 2 shown at least, the other 2 only when they are not 0. */
	public String price(BigDecimal value) {
		return value == null ? "" : format(value, "#,##0.00##");
	}

	public String quantity(BigDecimal value) {
		return value == null ? "" : format(value, "#,##0.###");
	}

	public String pct(BigDecimal value) {
		return value == null ? "" : format(value, "0.##");
	}

	public String date(LocalDate value) {
		return value == null ? "" : DATE.format(value);
	}

	/** True when the value is present and not 0 (e.g. print the discount column only if a line has one). */
	public boolean nonZero(BigDecimal value) {
		return value != null && value.signum() != 0;
	}

	private static String format(BigDecimal value, String pattern) {
		DecimalFormat format = new DecimalFormat(pattern, SYMBOLS);
		format.setRoundingMode(RoundingMode.HALF_UP);
		return format.format(value);
	}

	private static DecimalFormatSymbols symbols() {
		DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
		symbols.setDecimalSeparator(',');
		symbols.setGroupingSeparator('\u00A0');
		symbols.setMinusSign('-');
		symbols.setZeroDigit('0');
		return symbols;
	}

}
