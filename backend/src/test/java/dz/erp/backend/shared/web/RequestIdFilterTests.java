package dz.erp.backend.shared.web;

import java.io.IOException;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The filter alone: an exception thrown by a later filter is logged ONCE, rethrown, and the MDC is cleaned. */
@ExtendWith(OutputCaptureExtension.class)
class RequestIdFilterTests {

	@Test
	void anExceptionFromTheChainIsLoggedOnceAndRethrown(CapturedOutput output) {
		RequestIdFilter filter = new RequestIdFilter();
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/things");
		MockHttpServletResponse response = new MockHttpServletResponse();
		String[] seenInMdc = new String[1];

		assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
			seenInMdc[0] = MDC.get(RequestIdFilter.MDC_KEY);
			throw new ServletException("boom in a filter");
		})).isInstanceOf(ServletException.class).hasMessage("boom in a filter");

		String id = RequestIdFilter.currentId(request);
		assertThat(id).matches("[A-Z0-9]{12}").isEqualTo(seenInMdc[0]);
		assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo(id);
		assertThat(output.getOut().lines().filter(l -> l.contains("unhandled exception"))).hasSize(1);
		assertThat(output.getOut()).contains("boom in a filter");
		assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
	}

	@Test
	void healthAndActuatorAreNotLogged(CapturedOutput output) throws ServletException, IOException {
		RequestIdFilter filter = new RequestIdFilter();
		for (String path : new String[] { "/api/health", "/actuator/health/liveness", "/api/things" }) {
			filter.doFilter(new MockHttpServletRequest("GET", path), new MockHttpServletResponse(), (req, res) -> {
			});
		}
		assertThat(output.getOut()).doesNotContain("GET /api/health ").doesNotContain("/actuator")
			.contains("GET /api/things 200 ");
		assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
	}

}
