package dz.erp.backend.shared.web;

import java.util.Map;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/health} — anonymous, public through Caddy, for an external uptime monitor (UptimeRobot, Better
 * Stack): {@code 200 {"status":"UP"}} when the application and its database answer, {@code 503 {"status":"DOWN"}}
 * (or OUT_OF_SERVICE...) otherwise. The STATUS ONLY: no component, no version, no detail (Actuator itself is never
 * public: /actuator/** is answered 404 by Caddy and only Docker uses it inside the container).
 */
@RestController
class PublicHealthController {

	private final HealthEndpoint health;

	PublicHealthController(HealthEndpoint health) {
		this.health = health;
	}

	@GetMapping("/api/health")
	ResponseEntity<Map<String, String>> health() {
		Status status = health.health().getStatus();
		return ResponseEntity.status(Status.UP.equals(status) ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
			.cacheControl(CacheControl.noStore())
			.body(Map.of("status", status.getCode()));
	}

}
