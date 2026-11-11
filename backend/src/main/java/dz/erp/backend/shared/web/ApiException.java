package dz.erp.backend.shared.web;

import java.util.Map;

import org.springframework.http.HttpStatus;

/**
 * A business error that the API answers as JSON ({@link ApiError}) with the given HTTP status.
 * Throw it from any module; {@link ApiExceptionHandler} turns it into the response.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;

	private final String code;

	private final Map<String, Object> details;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, Map.of());
	}

	public ApiException(HttpStatus status, String code, String message, Map<String, Object> details) {
		super(message);
		this.status = status;
		this.code = code;
		this.details = details == null ? Map.of() : Map.copyOf(details);
	}

	public HttpStatus status() {
		return status;
	}

	public String code() {
		return code;
	}

	public ApiError toApiError() {
		return new ApiError(code, getMessage(), details);
	}

}
