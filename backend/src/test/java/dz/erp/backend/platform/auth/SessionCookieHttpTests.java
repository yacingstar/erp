package dz.erp.backend.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dz.erp.backend.TestcontainersConfiguration;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Over REAL HTTP (embedded Tomcat on a random port, JDK HttpClient = a minimal browser): the cookie attributes the
 * browser receives. MockMvc cannot check them (see AuthIntegrationTests).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class SessionCookieHttpTests {

	@LocalServerPort
	private int port;

	@Autowired
	private PostgreSQLContainer postgres;

	private final HttpClient http = HttpClient.newHttpClient();

	@Test
	void sessionCookieIsHttpOnlyAndCsrfCookieIsReadableByJavaScript() throws Exception {
		Onboarded tenant = OnboardingTestSupport.onboard(postgres, "Tenant Http", "0557000001", null);

		HttpResponse<String> csrf = send(HttpRequest.newBuilder(url("/api/auth/csrf")).GET());
		String xsrfHeader = setCookie(csrf, "XSRF-TOKEN").orElseThrow();
		assertThat(xsrfHeader).containsIgnoringCase("SameSite=Lax").doesNotContainIgnoringCase("HttpOnly");
		String xsrf = cookieValue(xsrfHeader);

		HttpResponse<String> login = send(HttpRequest.newBuilder(url("/api/auth/login"))
			.header("Content-Type", "application/json")
			.header("Cookie", "XSRF-TOKEN=" + xsrf)
			.header("X-XSRF-TOKEN", xsrf)
			.POST(HttpRequest.BodyPublishers.ofString(
					"{\"login\":\"" + tenant.phone() + "\",\"password\":\"" + tenant.password() + "\"}")));
		assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
		String sessionHeader = setCookie(login, "SESSION").orElseThrow();
		assertThat(sessionHeader).containsIgnoringCase("HttpOnly").containsIgnoringCase("SameSite=Lax")
			.contains("Path=/");

		HttpResponse<String> me = send(HttpRequest.newBuilder(url("/api/auth/me"))
			.header("Cookie", "SESSION=" + cookieValue(sessionHeader))
			.GET());
		assertThat(me.statusCode()).isEqualTo(200);
		assertThat(me.body()).contains("\"name\":\"Tenant Http\"");

		HttpResponse<String> anonymous = send(HttpRequest.newBuilder(url("/api/auth/me")).GET());
		assertThat(anonymous.statusCode()).isEqualTo(401);
		assertThat(anonymous.headers().firstValue("Content-Type")).hasValueSatisfying(
				type -> assertThat(type).startsWith("application/json"));
		assertThat(anonymous.body()).contains("UNAUTHENTICATED");
	}

	private URI url(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
		return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static Optional<String> setCookie(HttpResponse<?> response, String name) {
		List<String> headers = response.headers().allValues("Set-Cookie");
		return headers.stream().filter(h -> h.startsWith(name + "=")).reduce((first, last) -> last);
	}

	private static String cookieValue(String setCookieHeader) {
		String pair = setCookieHeader.split(";", 2)[0];
		return pair.substring(pair.indexOf('=') + 1);
	}

}
