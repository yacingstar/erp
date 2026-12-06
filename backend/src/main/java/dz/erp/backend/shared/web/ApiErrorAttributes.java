package dz.erp.backend.shared.web;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

/**
 * The JSON of Spring Boot's /error page, used for errors that never reach a controller (an exception thrown inside
 * a filter: Tomcat forwards the request to /error). Spring Boot's usual fields (timestamp, status, error, path, and
 * message / trace as configured by server.error.*) are kept; added, like our {@link ApiError}:
 * <ul>
 *   <li>{@code code}: INTERNAL_ERROR for a 5xx, otherwise {@code HTTP_<status>};</li>
 *   <li>{@code details.reference}: the request id (read from the request attribute set by {@link RequestIdFilter}:
 *       the MDC is already cleared when /error runs).</li>
 * </ul>
 * Replaces Spring Boot's own ErrorAttributes bean (it is only created when none exists).
 */
@Component
class ApiErrorAttributes extends DefaultErrorAttributes {

	@Override
	public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
		Map<String, Object> attributes = super.getErrorAttributes(webRequest, options);
		int status = attributes.get("status") instanceof Integer s ? s : 500;
		attributes.put("code", status >= 500 ? ApiExceptionHandler.INTERNAL_ERROR : "HTTP_" + status);
		Object reference = webRequest.getAttribute(RequestIdFilter.ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
		if (reference instanceof String id) {
			attributes.put("details", Map.of("reference", id));
		}
		return attributes;
	}

}
