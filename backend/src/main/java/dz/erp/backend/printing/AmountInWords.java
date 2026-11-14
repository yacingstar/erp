package dz.erp.backend.printing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * An amount in dinars and centimes, written in words, in French and in Arabic (pure Java, no Spring). Printed on
 * invoices: "Arrêtée la présente facture à la somme de : mille deux cent trente-quatre dinars et cinquante-six
 * centimes". The amount is rounded HALF_UP to the centime; from 0 to 999 999 999 999 999 999,99.
 * <p>
 * <b>French</b> (traditional spelling, the one used on invoices):
 * <ul>
 *   <li>hyphen between tens and units below 100 (trente-deux, quatre-vingt-un, soixante-dix-sept), but "et" instead
 *       for 21, 31, 41, 51, 61 and 71 (vingt et un, soixante et onze), never a hyphen around "cent", "mille",
 *       "million" (deux cent trente-quatre);</li>
 *   <li>"vingt" (in quatre-vingts) and "cent" take an s when multiplied and ending the number, or before a noun
 *       (million, milliard, dinars): quatre-vingts, deux cents, deux cents millions; not when another number follows
 *       or before "mille" (an adjective, always invariable): quatre-vingt-un, deux cent un, deux cent mille;</li>
 *   <li>"mille" alone for 1000 (never "un mille"), but "un million"; million, milliard, billion, billiard take an s
 *       from 2 on;</li>
 *   <li>"de" before "dinars" when the amount is a whole number of millions (un million de dinars);</li>
 *   <li>singular for 0 and 1 (zéro dinar, un dinar, un centime); no centimes part when there are none.</li>
 * </ul>
 * <b>Arabic</b> (Modern Standard Arabic, nominative; to be checked by an Arabic-speaking accountant):
 * <ul>
 *   <li>3 to 10 take the feminine form (ثلاثة … عشرة) because دينار, سنتيم, ألف, مليون are masculine; 11 = أحد عشر,
 *       12 = اثنا عشر; units before tens joined by و (واحد وعشرون); groups joined by و (ألف ومائتان …);</li>
 *   <li>the counted word after a number depends on its last two digits: 1 = دينار واحد, 2 = ديناران, 3-10 = plural
 *       (دنانير, آلاف, ملايين), 11-99 = accusative singular (دينارا, ألفا, مليونا), otherwise (100, 1000, 101…) singular
 *       (دينار, ألف); a dual just before its counted word loses its ن (مائتا دينار, ألفا دينار);</li>
 *   <li>صفر دينار for 0; no centimes part when there are none.</li>
 * </ul>
 * Digits are never used: the whole amount is in words.
 */
public final class AmountInWords {

	private static final BigDecimal MAX = new BigDecimal("1000000000000000000");

	private AmountInWords() {
	}

	// =====================================================================================================
	// French
	// =====================================================================================================

	private static final String[] FR_UNITS = { "zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit",
			"neuf", "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize" };

	private static final String[] FR_TENS = { "", "", "vingt", "trente", "quarante", "cinquante", "soixante" };

	/** 10^15, 10^12, 10^9, 10^6 (long scale: billion = 10^12). */
	private static final long[] FR_SCALES = { 1_000_000_000_000_000L, 1_000_000_000_000L, 1_000_000_000L, 1_000_000L };

	private static final String[] FR_SCALE_NAMES = { "billiard", "billion", "milliard", "million" };

	/** "mille deux cent trente-quatre dinars et cinquante-six centimes" for 1234.56. */
	public static String french(BigDecimal amount) {
		long[] parts = split(amount);
		long dinars = parts[0];
		long centimes = parts[1];
		String text;
		if (dinars == 0) {
			text = "zéro dinar";
		}
		else if (dinars == 1) {
			text = "un dinar";
		}
		else {
			boolean wholeMillions = dinars >= 1_000_000 && dinars % 1_000_000 == 0;
			text = frenchNumber(dinars) + (wholeMillions ? " de dinars" : " dinars");
		}
		if (centimes > 0) {
			text += " et " + frenchNumber(centimes) + (centimes == 1 ? " centime" : " centimes");
		}
		return text;
	}

	/** A whole number in French words (0 = "zéro"). */
	public static String frenchNumber(long n) {
		if (n < 0) {
			throw new IllegalArgumentException("negative: " + n);
		}
		if (n == 0) {
			return "zéro";
		}
		List<String> words = new ArrayList<>();
		for (int i = 0; i < FR_SCALES.length; i++) {
			int count = (int) (n / FR_SCALES[i] % 1000);
			if (n / FR_SCALES[i] >= 1000) {
				throw new IllegalArgumentException("too large: " + n);
			}
			if (count > 0) {
				// a noun follows (million...): "deux cents millions", "quatre-vingts millions"
				words.add(frenchBelow1000(count, false) + " " + FR_SCALE_NAMES[i] + (count > 1 ? "s" : ""));
			}
			n %= FR_SCALES[i];
		}
		int thousands = (int) (n / 1000);
		if (thousands == 1) {
			words.add("mille");
		}
		else if (thousands > 1) {
			// "mille" is an adjective: no s on vingt / cent before it ("deux cent mille", "quatre-vingt mille")
			words.add(frenchBelow1000(thousands, true) + " mille");
		}
		int rest = (int) (n % 1000);
		if (rest > 0) {
			words.add(frenchBelow1000(rest, false));
		}
		return String.join(" ", words);
	}

	/** 1..999; {@code invariable}: no plural s on "cent" / "quatre-vingt" (before "mille"). */
	private static String frenchBelow1000(int n, boolean invariable) {
		int hundreds = n / 100;
		int rest = n % 100;
		StringBuilder sb = new StringBuilder();
		if (hundreds > 0) {
			sb.append(hundreds == 1 ? "cent" : FR_UNITS[hundreds] + " cent");
			if (hundreds > 1 && rest == 0 && !invariable) {
				sb.append('s');
			}
		}
		if (rest > 0) {
			if (!sb.isEmpty()) {
				sb.append(' ');
			}
			sb.append(frenchBelow100(rest, invariable));
		}
		return sb.toString();
	}

	/** 1..99. */
	private static String frenchBelow100(int n, boolean invariable) {
		if (n <= 16) {
			return FR_UNITS[n];
		}
		if (n < 20) {
			return "dix-" + FR_UNITS[n - 10];
		}
		int tens = n / 10;
		int units = n % 10;
		if (tens <= 6) {
			if (units == 0) {
				return FR_TENS[tens];
			}
			return FR_TENS[tens] + (units == 1 ? " et un" : "-" + FR_UNITS[units]);
		}
		if (tens == 7) {
			return units == 1 ? "soixante et onze" : "soixante-" + frenchBelow100(10 + units, invariable);
		}
		if (tens == 8) {
			if (units == 0) {
				return invariable ? "quatre-vingt" : "quatre-vingts";
			}
			return "quatre-vingt-" + FR_UNITS[units];
		}
		return "quatre-vingt-" + frenchBelow100(10 + units, invariable);
	}

	// =====================================================================================================
	// Arabic
	// =====================================================================================================

	/** 3..10 in the feminine form (the counted words are masculine). */
	private static final String[] AR_UNITS = { "صفر", "واحد", "اثنان", "ثلاثة", "أربعة", "خمسة", "ستة", "سبعة",
			"ثمانية", "تسعة", "عشرة" };

	private static final String[] AR_TENS = { "", "", "عشرون", "ثلاثون", "أربعون", "خمسون", "ستون", "سبعون", "ثمانون",
			"تسعون" };

	private static final String[] AR_HUNDREDS = { "", "مائة", "مائتان", "ثلاثمائة", "أربعمائة", "خمسمائة", "ستمائة",
			"سبعمائة", "ثمانمائة", "تسعمائة" };

	/** A counted word: singular, dual, plural (3-10), accusative singular (11-99). */
	private record Noun(String singular, String dual, String plural, String accusative) {
	}

	private static final Noun DINAR = new Noun("دينار", "ديناران", "دنانير", "دينارا");

	private static final Noun CENTIME = new Noun("سنتيم", "سنتيمان", "سنتيمات", "سنتيما");

	private static final Noun[] AR_SCALES = { new Noun("كوادريليون", "كوادريليونان", "كوادريليونات", "كوادريليونا"),
			new Noun("تريليون", "تريليونان", "تريليونات", "تريليونا"),
			new Noun("مليار", "ملياران", "مليارات", "مليارا"), new Noun("مليون", "مليونان", "ملايين", "مليونا"),
			new Noun("ألف", "ألفان", "آلاف", "ألفا") };

	private static final long[] AR_SCALE_VALUES = { 1_000_000_000_000_000L, 1_000_000_000_000L, 1_000_000_000L,
			1_000_000L, 1_000L };

	/** "ألف ومائتان وأربعة وثلاثون دينارا وستة وخمسون سنتيما" for 1234.56. */
	public static String arabic(BigDecimal amount) {
		long[] parts = split(amount);
		String text = parts[0] == 0 ? "صفر " + DINAR.singular() : counted(parts[0], DINAR);
		if (parts[1] > 0) {
			text += " و" + counted(parts[1], CENTIME);
		}
		return text;
	}

	/** A whole number in Arabic words (0 = "صفر"), without a counted word. */
	public static String arabicNumber(long n) {
		if (n < 0) {
			throw new IllegalArgumentException("negative: " + n);
		}
		if (n == 0) {
			return AR_UNITS[0];
		}
		List<String> words = new ArrayList<>();
		for (int i = 0; i < AR_SCALE_VALUES.length; i++) {
			if (n / AR_SCALE_VALUES[i] >= 1000) {
				throw new IllegalArgumentException("too large: " + n);
			}
			int count = (int) (n / AR_SCALE_VALUES[i]);
			if (count > 0) {
				words.add(counted(count, AR_SCALES[i]));
			}
			n %= AR_SCALE_VALUES[i];
		}
		if (n > 0) {
			words.add(arabicBelow1000((int) n));
		}
		return String.join(" و", words);
	}

	/** {@code n} (&gt; 0) followed by the counted word in the right form. */
	private static String counted(long n, Noun noun) {
		if (n == 1) {
			// "دينار واحد" for the currency; "ألف", "مليون" alone for a group
			return noun == DINAR || noun == CENTIME ? noun.singular() + " " + AR_UNITS[1] : noun.singular();
		}
		if (n == 2) {
			return noun.dual();
		}
		long lastTwo = n % 100;
		if (lastTwo >= 3 && lastTwo <= 10) {
			return arabicNumber(n) + " " + noun.plural();
		}
		if (lastTwo >= 11) {
			return arabicNumber(n) + " " + noun.accusative();
		}
		String words = arabicNumber(n);
		if (lastTwo == 0 && words.endsWith("ان")) {
			// a dual just before its counted word (construct state): مائتان → مائتا دينار, ألفان → ألفا دينار
			words = words.substring(0, words.length() - 1);
		}
		return words + " " + noun.singular();
	}

	/** 1..999: hundreds, then units و tens. */
	private static String arabicBelow1000(int n) {
		int hundreds = n / 100;
		int rest = n % 100;
		List<String> words = new ArrayList<>();
		if (hundreds > 0) {
			words.add(AR_HUNDREDS[hundreds]);
		}
		if (rest > 0) {
			words.add(arabicBelow100(rest));
		}
		return String.join(" و", words);
	}

	/** 1..99. */
	private static String arabicBelow100(int n) {
		if (n <= 10) {
			return AR_UNITS[n];
		}
		if (n == 11) {
			return "أحد عشر";
		}
		if (n == 12) {
			return "اثنا عشر";
		}
		if (n < 20) {
			return AR_UNITS[n - 10] + " عشر";
		}
		int units = n % 10;
		return units == 0 ? AR_TENS[n / 10] : AR_UNITS[units] + " و" + AR_TENS[n / 10];
	}

	// =====================================================================================================

	/** [dinars, centimes] of an amount rounded HALF_UP to 2 decimals. */
	private static long[] split(BigDecimal amount) {
		if (amount == null) {
			throw new IllegalArgumentException("amount is null");
		}
		BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
		if (rounded.signum() < 0 || rounded.compareTo(MAX) >= 0) {
			throw new IllegalArgumentException("amount out of range: " + amount);
		}
		BigDecimal dinars = rounded.setScale(0, RoundingMode.DOWN);
		long centimes = rounded.subtract(dinars).movePointRight(2).longValueExact();
		return new long[] { dinars.longValueExact(), centimes };
	}

}
