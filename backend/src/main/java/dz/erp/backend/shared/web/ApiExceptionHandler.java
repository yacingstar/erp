package dz.erp.backend.shared.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.util.DisconnectedClientHelper;

/**
 * Turns exceptions thrown by controllers into JSON errors ({@link ApiError}) instead of HTML pages.
 * Errors raised by Spring Security filters (not logged in, CSRF) are answered by the security configuration.
 * Anything not handled by a specific method below ends in {@link #handleUnexpected}: 500 INTERNAL_ERROR with the
 * request id as {@code details.reference} (the user gives it to support, who finds it in the logs).
 */
@RestControllerAdvice
class ApiExceptionHandler {

	private static final Log logger = LogFactory.getLog(ApiExceptionHandler.class);

	static final String INTERNAL_ERROR = "INTERNAL_ERROR";

	/** PostgreSQL error messages name the constraint: ... violates unique constraint "product_company_id_code_key". */
	private static final Pattern CONSTRAINT = Pattern.compile("constraint \"([^\"]+)\"");

	@ExceptionHandler(ApiException.class)
	ResponseEntity<ApiError> handleApiException(ApiException ex) {
		return ResponseEntity.status(ex.status()).body(ex.toApiError());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException ex) {
		Map<String, Object> fields = new LinkedHashMap<>();
		for (FieldError error : ex.getBindingResult().getFieldErrors()) {
			fields.putIfAbsent(error.getField(), error.getDefaultMessage());
		}
		return ResponseEntity.badRequest()
			.body(new ApiError("VALIDATION_ERROR", "Données invalides.", Map.of("fields", fields)));
	}

	/** A constraint on a method parameter (e.g. {@code @RequestParam @Positive}) failed. */
	@ExceptionHandler(HandlerMethodValidationException.class)
	ResponseEntity<ApiError> handleMethodValidation(HandlerMethodValidationException ex) {
		Map<String, Object> fields = new LinkedHashMap<>();
		ex.getParameterValidationResults().forEach(result -> fields.putIfAbsent(
				result.getMethodParameter().getParameterName(),
				result.getResolvableErrors().isEmpty() ? "invalide"
						: result.getResolvableErrors().getFirst().getDefaultMessage()));
		return ResponseEntity.badRequest()
			.body(new ApiError("VALIDATION_ERROR", "Données invalides.", Map.of("fields", fields)));
	}

	/** {@code ?page=abc}, {@code /products/xyz}: a parameter of the wrong type. */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
		return ResponseEntity.badRequest().body(Errors.validation(ex.getName(), "valeur invalide").toApiError());
	}

	@ExceptionHandler(MissingServletRequestParameterException.class)
	ResponseEntity<ApiError> handleMissingParameter(MissingServletRequestParameterException ex) {
		return ResponseEntity.badRequest().body(Errors.validation(ex.getParameterName(), "obligatoire").toApiError());
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	ResponseEntity<ApiError> handleMissingPart(MissingServletRequestPartException ex) {
		return ResponseEntity.badRequest().body(Errors.validation(ex.getRequestPartName(), "obligatoire").toApiError());
	}

	/** Upload above spring.servlet.multipart.max-file-size / max-request-size. */
	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<ApiError> handleTooLarge(MaxUploadSizeExceededException ex) {
		Map<String, Object> details = ex.getMaxUploadSize() > 0 ? Map.of("maxBytes", ex.getMaxUploadSize()) : Map.of();
		return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
			.body(new ApiError("FILE_TOO_LARGE", "Fichier trop volumineux.", details));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException ex) {
		return ResponseEntity.badRequest().body(ApiError.of("BAD_REQUEST", "Corps de requête JSON invalide."));
	}

	/**
	 * The database refused a write because of a constraint. The services check uniqueness first, so this happens
	 * only in a race (two users saving the same code at the same moment): answered 409 with the same codes as the
	 * service checks, guessed from the constraint name (Postgres default names: {@code <table>_company_id_code_key},
	 * {@code ..._barcode_uq}...).
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	ResponseEntity<ApiError> handleDataIntegrity(DataIntegrityViolationException ex) {
		String constraint = constraintName(ex);
		String code;
		if (constraint == null) {
			code = "DATA_CONFLICT";
		}
		else if (constraint.contains("supplier_invoice")) {
			code = "DUPLICATE_SUPPLIER_INVOICE";
		}
		else if (constraint.equals("purchase_invoice_receipt_receipt_uq")) {
			code = "RECEIPT_ALREADY_INVOICED";
		}
		else if (constraint.equals("cash_session_account_open_uq")) {
			code = "CASH_SESSION_ALREADY_OPEN";              // two "open" clicks at the same moment (report 20)
		}
		else if (constraint.startsWith("opening_balance_company_") && constraint.endsWith("_uq")) {
			code = "OPENING_BALANCE_EXISTS";                 // one opening balance per customer / supplier
		}
		else if (constraint.equals("treasury_account_company_code_uq")) {
			code = "DUPLICATE_CODE";
		}
		else if (constraint.contains("barcode")) {
			code = "DUPLICATE_BARCODE";
		}
		else if (constraint.endsWith("_code_key")) {
			code = "DUPLICATE_CODE";
		}
		else if (constraint.endsWith("_name_key")) {
			code = "DUPLICATE_NAME";
		}
		else {
			code = "DATA_CONFLICT";
		}
		logger.info("constraint violation answered as " + code + ": " + constraint);
		Map<String, Object> details = constraint == null ? Map.of() : Map.of("constraint", constraint);
		return ResponseEntity.status(HttpStatus.CONFLICT)
			.body(new ApiError(code, "Conflit avec des données existantes.", details));
	}

	/** {@code @PreAuthorize} refused: the user is logged in but lacks the permission. */
	@ExceptionHandler(AccessDeniedException.class)
	ResponseEntity<ApiError> handleAccessDenied(AccessDeniedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
			.body(ApiError.of("FORBIDDEN", "Vous n'avez pas la permission de faire cette action."));
	}

	/**
	 * Last resort: every other exception.
	 * <ul>
	 *   <li>Spring MVC's own HTTP errors ({@link ErrorResponse}: 404 no such resource, 405 method not allowed, 415...)
	 *       keep their status and are answered {@code HTTP_<status>}; not an error of ours, so no ERROR log.</li>
	 *   <li>Spring Security's "not authenticated" is rethrown: its filter answers 401 as before.</li>
	 *   <li>The client went away (download cancelled): nothing to answer, nothing to log above DEBUG.</li>
	 *   <li>Anything else is a bug or an outage: logged ONCE here, at ERROR with the stack trace (the MDC adds
	 *       requestId / tenantId / userId), answered 500 INTERNAL_ERROR + {@code details.reference}.</li>
	 * </ul>
	 */
	@ExceptionHandler(Exception.class)
	ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) throws Exception {
		if (ex instanceof AuthenticationException) {
			throw ex;
		}
		if (DisconnectedClientHelper.isClientDisconnectedException(ex)) {
			logger.debug("client disconnected: " + ex);
			return null;
		}
		if (ex instanceof ErrorResponse errorResponse) {
			int status = errorResponse.getStatusCode().value();
			if (logger.isDebugEnabled()) {
				logger.debug("answered HTTP_" + status + ": " + ex);
			}
			return ResponseEntity.status(status)
				.headers(errorResponse.getHeaders())
				.body(ApiError.of("HTTP_" + status, errorResponse.getBody().getTitle()));
		}
		logger.error("unexpected error: " + request.getMethod() + " " + request.getRequestURI(), ex);
		String reference = RequestIdFilter.currentId(request);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
			.body(new ApiError(INTERNAL_ERROR, "Une erreur inattendue s'est produite.",
					reference == null ? Map.of() : Map.of("reference", reference)));
	}

	private static String constraintName(Throwable ex) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t.getMessage() != null) {
				Matcher matcher = CONSTRAINT.matcher(t.getMessage());
				if (matcher.find()) {
					return matcher.group(1);
				}
			}
		}
		return null;
	}

}
