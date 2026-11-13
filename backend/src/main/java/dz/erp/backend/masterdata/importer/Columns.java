package dz.erp.backend.masterdata.importer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dz.erp.backend.shared.web.Errors;

/**
 * The columns of an import file, found by their (French) header text.
 * <p>
 * Headers are compared loosely: case, accents, extra spaces and a trailing "*" (required mark of the template) are
 * ignored, so "Désignation FR *", "designation fr" and "DESIGNATION  FR" are the same column. Column order does not
 * matter; unknown columns are ignored. A missing required column stops the import: MISSING_COLUMN.
 */
final class Columns {

	/** One expected column. {@code label} is the header written in the template. */
	record Spec(String key, String label, boolean required) {

		static Spec required(String key, String label) {
			return new Spec(key, label, true);
		}

		static Spec optional(String key, String label) {
			return new Spec(key, label, false);
		}

		/** The header as written in the template: required columns end with " *". */
		String templateHeader() {
			return required ? label + " *" : label;
		}

	}

	/** key → column index in the file, and the header text as written in the file (for error messages). */
	private final Map<String, Integer> indexByKey = new HashMap<>();

	private final Map<String, String> headerByKey = new HashMap<>();

	private Columns() {
	}

	/** Matches the file's headers against the specs; throws MISSING_COLUMN / DUPLICATE_COLUMN. */
	static Columns resolve(List<String> headers, List<Spec> specs) {
		Map<String, Integer> byNormalizedHeader = new HashMap<>();
		for (int i = 0; i < headers.size(); i++) {
			String normalized = normalize(headers.get(i));
			if (normalized.isEmpty()) {
				continue;
			}
			if (byNormalizedHeader.putIfAbsent(normalized, i) != null) {
				throw Errors.badRequest("DUPLICATE_COLUMN", "Colonne en double : " + headers.get(i) + ".",
						Map.of("column", headers.get(i).strip()));
			}
		}
		Columns columns = new Columns();
		List<String> missing = new ArrayList<>();
		for (Spec spec : specs) {
			Integer index = byNormalizedHeader.get(normalize(spec.label()));
			if (index == null) {
				if (spec.required()) {
					missing.add(spec.label());
				}
				continue;
			}
			columns.indexByKey.put(spec.key(), index);
			columns.headerByKey.put(spec.key(), headers.get(index).strip());
		}
		if (!missing.isEmpty()) {
			throw Errors.badRequest("MISSING_COLUMN", "Colonne(s) obligatoire(s) absente(s) : " + String.join(", ", missing) + ".",
					Map.of("columns", missing));
		}
		return columns;
	}

	/** Adds a column found by the caller (e.g. a "Prix ..." column). */
	void add(String key, int index, String header) {
		indexByKey.put(key, index);
		headerByKey.put(key, header.strip());
	}

	boolean has(String key) {
		return indexByKey.containsKey(key);
	}

	Integer index(String key) {
		return indexByKey.get(key);
	}

	/** The header as written in the user's file (used in the error list). */
	String header(String key) {
		return headerByKey.get(key);
	}

	/** "  Désignation FR * " → "designation fr". */
	static String normalize(String header) {
		if (header == null) {
			return "";
		}
		String noAccents = Normalizer.normalize(header, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
		String text = noAccents.replace(' ', ' ').replace('﻿', ' ').toLowerCase(Locale.ROOT).strip();
		if (text.endsWith("*")) {
			text = text.substring(0, text.length() - 1);
		}
		return text.replaceAll("\\s+", " ").strip();
	}

}
