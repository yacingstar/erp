package dz.erp.backend.shared.web;

import java.util.Map;

import org.springframework.http.HttpStatus;

/**
 * The common API errors, so every module answers them the same way ({@code {"code","message","details"}}).
 * <ul>
 *   <li>{@code NOT_FOUND} 404: unknown id, AND a row of another company (we never reveal that it exists);</li>
 *   <li>{@code VALIDATION_ERROR} 400, details {@code {"fields": {"<field>": "<reason>"}}} (same shape as the
 *       bean-validation errors);</li>
 *   <li>{@code INVALID_REFERENCE} 400: an id in the body (familyId, priceLevelId...) that is unknown, of another
 *       company, or archived;</li>
 *   <li>{@code DUPLICATE_CODE} / {@code DUPLICATE_NAME} / {@code DUPLICATE_BARCODE} 409;</li>
 *   <li>{@code IN_USE} 409: can't archive, still used by active rows (details = how many, per kind).</li>
 * </ul>
 */
public final class Errors {

	private Errors() {
	}

	public static ApiException notFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Élément introuvable.");
	}

	public static ApiException validation(String field, String reason) {
		return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Données invalides.",
				Map.of("fields", Map.of(field, reason)));
	}

	public static ApiException invalidReference(String field, Object id) {
		return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REFERENCE",
				"Élément lié introuvable ou archivé : " + field + ".", Map.of("field", field, "id", String.valueOf(id)));
	}

	public static ApiException duplicateCode(String code) {
		return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_CODE", "Ce code existe déjà.",
				Map.of("field", "code", "value", code));
	}

	public static ApiException duplicateName(String name) {
		return new ApiException(HttpStatus.CONFLICT, "DUPLICATE_NAME", "Ce nom existe déjà.",
				Map.of("field", "name", "value", name));
	}

	/** {@code counts}: e.g. {"products": 12}; only the kinds with a count above 0 should be given. */
	public static ApiException inUse(Map<String, Long> counts) {
		return new ApiException(HttpStatus.CONFLICT, "IN_USE",
				"Impossible d'archiver : cet élément est encore utilisé.", Map.of("usedBy", counts));
	}

	public static ApiException conflict(String code, String message) {
		return new ApiException(HttpStatus.CONFLICT, code, message);
	}

	public static ApiException conflict(String code, String message, Map<String, Object> details) {
		return new ApiException(HttpStatus.CONFLICT, code, message, details);
	}

	public static ApiException badRequest(String code, String message, Map<String, Object> details) {
		return new ApiException(HttpStatus.BAD_REQUEST, code, message, details);
	}

	// ---------- documents (purchases, stock, later sales) ----------

	/** 409 NOT_DRAFT: only a draft can be changed, deleted or validated. */
	public static ApiException notDraft(String status) {
		return new ApiException(HttpStatus.CONFLICT, "NOT_DRAFT",
				"Seul un brouillon peut être modifié, supprimé ou validé.", Map.of("status", status));
	}

	/** 409 NOT_VALIDATED: only a validated document can be cancelled. */
	public static ApiException notValidated(String status) {
		return new ApiException(HttpStatus.CONFLICT, "NOT_VALIDATED", "Seul un document validé peut être annulé.",
				Map.of("status", status));
	}

	/**
	 * 409 STALE_VERSION (optimistic locking, V22): the row was saved by someone else since the form was loaded; the
	 * screen offers to reload it. {@code currentVersion} = the version in the database now.
	 */
	public static ApiException staleVersion(long currentVersion) {
		return new ApiException(HttpStatus.CONFLICT, "STALE_VERSION",
				"Ce document a été modifié par quelqu'un d'autre : rechargez-le.", Map.of("currentVersion", currentVersion));
	}

	/** 409 EMPTY_DOCUMENT: a document without lines can't be validated. */
	public static ApiException emptyDocument() {
		return new ApiException(HttpStatus.CONFLICT, "EMPTY_DOCUMENT", "Le document n'a aucune ligne.");
	}

}
