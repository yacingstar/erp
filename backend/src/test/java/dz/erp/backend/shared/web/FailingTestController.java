package dz.erp.backend.shared.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * TEST SOURCES ONLY (never in the application): an endpoint that fails with an unexpected exception, to prove the
 * whole path "bug -> 500 INTERNAL_ERROR + reference -> one ERROR log line" (LoggingSupportIntegrationTests).
 * Not under a business prefix, so EndpointPermissionTests does not look at it; it needs a logged-in user like
 * every other /api endpoint.
 */
@RestController
class FailingTestController {

	static final String PATH = "/api/test-only/fail";

	@GetMapping(PATH)
	String fail() {
		throw new IllegalStateException("test-only failure");
	}

}
