package dz.erp.backend.printing;

import java.util.Locale;
import java.util.Map;

import dz.erp.backend.shared.web.Errors;

/**
 * Language of a printed document: FR, AR (right-to-left) or BILINGUAL (French and Arabic labels). Digits are always
 * Latin (0-9). The company's default is company.document_language; a request may ask for another one.
 */
public enum PrintLanguage {

	FR, AR, BILINGUAL;

	private static final Map<String, PrintLanguage> PARAMS = Map.of("fr", FR, "ar", AR, "bilingual", BILINGUAL);

	/**
	 * The {@code ?lang=} parameter: fr, ar or bilingual (any case); null / blank = none (the company default applies);
	 * anything else = 400 VALIDATION_ERROR on "lang".
	 */
	public static PrintLanguage fromParam(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		PrintLanguage language = PARAMS.get(value.trim().toLowerCase(Locale.ROOT));
		if (language == null) {
			throw Errors.validation("lang", "fr, ar ou bilingual");
		}
		return language;
	}

	/** company.document_language (FR, AR, BILINGUAL); unknown = FR. */
	static PrintLanguage ofSetting(String value) {
		try {
			return value == null ? FR : valueOf(value);
		}
		catch (IllegalArgumentException ex) {
			return FR;
		}
	}

}
