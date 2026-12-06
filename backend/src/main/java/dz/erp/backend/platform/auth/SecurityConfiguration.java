package dz.erp.backend.platform.auth;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.web.ApiError;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;

/**
 * Spring Security for a JSON API used by a same-origin SPA (Vite proxies /api in dev, Caddy in production).
 * <ul>
 *   <li>Authentication: our own POST /api/auth/login (no form login, no HTTP Basic); the logged-in user is kept in
 *       the HTTP session (Spring Session JDBC, cookie SESSION, httpOnly).</li>
 *   <li>Errors are JSON: not logged in = 401, forbidden / bad CSRF token = 403. Never a redirect or an HTML login
 *       page.</li>
 *   <li>CSRF: token in a cookie XSRF-TOKEN readable by JavaScript; every POST/PUT/PATCH/DELETE must send it back in
 *       the header X-XSRF-TOKEN. Another site can make the browser send our cookies, but it cannot READ our cookie,
 *       so it cannot put the right value in the header.</li>
 *   <li>Method security on: {@code @PreAuthorize("hasAuthority('sales.create')")} works on any bean.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfiguration {

	/** Passwords are stored as "{bcrypt}$2a$10$...": the prefix says which algorithm, so it can change later. */
	@Bean
	PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	/** Shared by the CSRF filter and the login endpoint (which issues a new token after login). */
	@Bean
	CookieCsrfTokenRepository csrfTokenRepository(@Value("${erp.security.secure-cookies:false}") boolean secureCookies) {
		CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();  // JS must read it
		repository.setCookiePath("/");
		// prod (application-prod.yaml): Secure = sent over HTTPS only, like the SESSION cookie
		repository.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secureCookies));
		return repository;
	}

	/** Where the logged-in user (security context) lives between requests: the HTTP session. */
	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	@Bean
	SecurityFilterChain apiSecurity(HttpSecurity http, AuthService authService,
			CookieCsrfTokenRepository csrfTokenRepository, SecurityContextRepository securityContextRepository,
			JsonMapper jsonMapper) {
		http
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
				// health: GET /api/health (status only, public through Caddy for the uptime monitor) and the Actuator
				// probes (Docker healthcheck inside the container; Caddy never forwards /actuator)
				.requestMatchers(HttpMethod.GET, "/api/health", "/actuator/health", "/actuator/health/liveness",
						"/actuator/health/readiness").permitAll()
				.requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
				.requestMatchers("/error").permitAll()
				.anyRequest().authenticated())
			// Plain handler: the token value in the header is compared as is with the cookie
			// (the SPA reads the XSRF-TOKEN cookie, or the value returned by GET /api/auth/csrf).
			.csrf(csrf -> csrf
				.csrfTokenRepository(csrfTokenRepository)
				.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
			.securityContext(context -> context.securityContextRepository(securityContextRepository))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
			// No "saved request" for anonymous 401s: it would create a session for every anonymous call.
			.requestCache(cache -> cache.requestCache(new NullRequestCache()))
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(logout -> logout
				.logoutUrl("/api/auth/logout")                   // POST only, with CSRF token
				.logoutSuccessHandler((request, response, authentication) -> {
					// runs before CurrentUserFilter: the ids come from the authentication, not from the MDC
					if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
						BusinessLog.log("logout", "userId", user.userId(), "tenantId", user.tenantId().value());
					}
					response.setStatus(HttpStatus.NO_CONTENT.value());
				}))
			.exceptionHandling(errors -> errors
				.authenticationEntryPoint((request, response, ex) -> writeError(jsonMapper, response,
						HttpStatus.UNAUTHORIZED, ApiError.of("UNAUTHENTICATED", "Connexion requise.")))
				.accessDeniedHandler((request, response, ex) -> writeError(jsonMapper, response,
						HttpStatus.FORBIDDEN, ex instanceof CsrfException
								? ApiError.of("CSRF_INVALID", "Jeton CSRF manquant ou invalide. Rechargez la page.")
								: ApiError.of("FORBIDDEN", "Vous n'avez pas la permission de faire cette action."))))
			.addFilterBefore(new SessionValidationFilter(authService, securityContextRepository,
					(response, status, error) -> writeError(jsonMapper, response, HttpStatus.valueOf(status), error)),
					AnonymousAuthenticationFilter.class);
		return http.build();
	}

	private static void writeError(JsonMapper jsonMapper, HttpServletResponse response, HttpStatus status,
			ApiError error) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		jsonMapper.writeValue(response.getOutputStream(), error);
	}

}
