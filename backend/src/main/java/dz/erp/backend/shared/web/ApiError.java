package dz.erp.backend.shared.web;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The JSON body of every error answered by the API: {@code {"code": "...", "message": "...", "details": {...}}}.
 * <p>
 * {@code code} is stable (the frontend translates it, in French or Arabic); {@code message} is a French fallback
 * for developers and logs; {@code details} is optional extra data (left out when empty).
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(String code, String message, Map<String, Object> details) {

	public ApiError {
		details = details == null ? Map.of() : Map.copyOf(details);
	}

	public static ApiError of(String code, String message) {
		return new ApiError(code, message, Map.of());
	}

}
