package dz.erp.backend.shared.web;

import java.util.Map;

import jakarta.servlet.RequestDispatcher;

import org.junit.jupiter.api.Test;

import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** The /error JSON (errors thrown inside filters, answered by Spring Boot's error page). */
class ApiErrorAttributesTests {

	@Test
	void a500GetsInternalErrorAndTheReference() {
		Map<String, Object> attributes = attributes(500, "ABCDEFGH1234");
		assertThat(attributes).containsEntry("code", "INTERNAL_ERROR")
			.containsEntry("details", Map.of("reference", "ABCDEFGH1234"))
			.containsEntry("status", 500)
			.doesNotContainKey("trace");
	}

	@Test
	void anotherStatusGetsHttpStatusCode() {
		assertThat(attributes(404, "ABCDEFGH1234")).containsEntry("code", "HTTP_404");
	}

	private static Map<String, Object> attributes(int status, String reference) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
		request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
		request.setAttribute(RequestIdFilter.ATTRIBUTE, reference);
		return new ApiErrorAttributes().getErrorAttributes(new ServletWebRequest(request),
				ErrorAttributeOptions.defaults());
	}

}
