package dz.erp.backend.platform.auth;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiError;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login API for the SPA. All answers are JSON.
 * <pre>
 * GET  /api/auth/csrf            → {"headerName":"X-XSRF-TOKEN","token":"..."} (+ cookie XSRF-TOKEN)   anonymous
 * POST /api/auth/login           {"login":"0550...","password":"...","language":"ar"} → me              anonymous + CSRF
 *                                ("language" optional: the choice made on the login page, saved on the user)
 *                                429 TOO_MANY_ATTEMPTS + Retry-After: too many failures (LoginRateLimiter)
 * POST /api/auth/select-company  {"companyId":12} → me                                                  logged in + CSRF
 * GET  /api/auth/me              → me                                                                    logged in
 * POST /api/auth/logout          → 204 (handled by Spring Security, see SecurityConfiguration)           CSRF
 * POST /api/auth/change-password {"currentPassword","newPassword"} → 204                                 logged in + CSRF
 * PUT  /api/auth/me/language     {"language":"fr"|"ar"|"en"} → me                                        logged in + CSRF
 * </pre>
 */
@RestController
@RequestMapping("/api/auth")
class AuthController {

	/** {@code language} is optional ("fr", "ar" or "en"): when present it is saved on the user (the login-page choice wins). */
	record LoginRequest(@NotBlank @Size(max = 254) String login, @NotBlank @Size(max = 200) String password,
			@Pattern(regexp = "fr|ar|en") String language) {
	}

	record SelectCompanyRequest(@NotNull @Positive Long companyId) {
	}

	/** Length rules of the new password are checked by the service, which answers with precise error codes. */
	record ChangePasswordRequest(@NotNull @Size(max = 200) String currentPassword,
			@NotNull @Size(max = 200) String newPassword) {
	}

	record LanguageRequest(@NotNull @Pattern(regexp = "fr|ar|en") String language) {
	}

	private final AuthService authService;

	private final SecurityContextRepository securityContextRepository;

	private final CookieCsrfTokenRepository csrfTokenRepository;

	private final LoginRateLimiter rateLimiter;

	AuthController(AuthService authService, SecurityContextRepository securityContextRepository,
			CookieCsrfTokenRepository csrfTokenRepository, LoginRateLimiter rateLimiter) {
		this.authService = authService;
		this.rateLimiter = rateLimiter;
		this.securityContextRepository = securityContextRepository;
		this.csrfTokenRepository = csrfTokenRepository;
	}

	/**
	 * The CSRF token for the SPA. Reading the token here also makes Spring Security write the XSRF-TOKEN cookie.
	 * The SPA calls it once at start-up (and after logout), then sends the value in the X-XSRF-TOKEN header of every
	 * POST/PUT/PATCH/DELETE.
	 */
	@GetMapping("/csrf")
	Map<String, String> csrf(CsrfToken token) {
		return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
	}

	/**
	 * Refused at once (429, before the password is checked) when the client IP or the login already has too many
	 * failures in the window; every failure (any exception: wrong password, unknown login, locked, inactive...) is
	 * counted, a success clears the login's counter. The client IP is the proxy-checked remote address (see
	 * {@link LoginRateLimiter}).
	 */
	@PostMapping("/login")
	ResponseEntity<?> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		String ip = request.getRemoteAddr();
		Optional<Duration> wait = rateLimiter.blocked(ip, body.login());
		if (wait.isPresent()) {
			BusinessLog.log("login_refused", "reason", "TOO_MANY_ATTEMPTS", "ip", ip);
			long seconds = wait.get().toSeconds();
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
				.body(new ApiError("TOO_MANY_ATTEMPTS",
						"Trop de tentatives de connexion. Réessayez dans " + ((seconds + 59) / 60) + " min.",
						Map.of("retryAfterSeconds", seconds, "retryAfterMinutes", (seconds + 59) / 60)));
		}
		CurrentUser user;
		try {
			user = authService.login(body.login(), body.password());
		}
		catch (RuntimeException ex) {
			rateLimiter.recordFailure(ip, body.login());
			// reason code only (never the login typed or the password)
			BusinessLog.log("login_refused", "reason", ex instanceof ApiException api ? api.code() : "ERROR", "ip", ip);
			throw ex;
		}
		rateLimiter.recordSuccess(body.login());
		if (body.language() != null) {
			// The person chose a language on the login page: it becomes their saved language.
			CurrentUserContext.runAs(user, () -> authService.changeLanguage(user, body.language()));
		}

		// Session fixation protection: a session that existed before the login gets a NEW id (the old id, which
		// someone else might know, becomes useless). Without an existing session, a brand-new one is created below.
		if (request.getSession(false) != null) {
			request.changeSessionId();
		}
		// New CSRF token after login (the cookie XSRF-TOKEN of this response carries it).
		csrfTokenRepository.saveToken(csrfTokenRepository.generateToken(request), request, response);

		storeInSession(user, request, response);
		BusinessLog.log("login", "userId", user.userId(), "tenantId", user.tenantId().value());
		return ResponseEntity.ok(CurrentUserContext.callAs(user, () -> authService.me(user)));
	}

	@PostMapping("/select-company")
	MeResponse selectCompany(@Valid @RequestBody SelectCompanyRequest body, HttpServletRequest request,
			HttpServletResponse response) {
		CurrentUser user = authService.selectCompany(CurrentUserContext.require(), body.companyId());
		storeInSession(user, request, response);
		BusinessLog.log("company_switch", "userId", user.userId(), "tenantId", user.tenantId().value(), "companyId",
				user.companyId());
		return CurrentUserContext.callAs(user, () -> authService.me(user));
	}

	@GetMapping("/me")
	MeResponse me() {
		return authService.me(CurrentUserContext.require());
	}

	/**
	 * Changes the password; the user's other sessions are ended and this one stays logged in, under a NEW session id.
	 * A wrong current password counts as a failed login: if it locks the account, ALL the user's sessions (this one
	 * too) are ended and the answer is 423 ACCOUNT_LOCKED.
	 */
	@PostMapping("/change-password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void changePassword(@Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
		HttpSession session = request.getSession(false);       // exists: the user is logged in
		try {
			authService.changePassword(CurrentUserContext.require(), body.currentPassword(), body.newPassword(),
					session == null ? null : session.getId());
		}
		catch (AccountLockedException ex) {
			// The service already deleted every session of the user; invalidate() also expires this browser's cookie.
			if (session != null) {
				session.invalidate();
			}
			SecurityContextHolder.clearContext();
			throw ex;
		}
		// The other sessions are gone; this one gets a new id (whoever knew the old id can't use it any more).
		// Done AFTER ending the other sessions: they are found by the ids stored in the database, which still holds
		// the old id of this session until the end of the request.
		if (session != null) {
			request.changeSessionId();
		}
	}

	/** Saves the interface language of the user (used by the SPA after login). */
	@PutMapping("/me/language")
	MeResponse changeLanguage(@Valid @RequestBody LanguageRequest body) {
		CurrentUser user = CurrentUserContext.require();
		authService.changeLanguage(user, body.language());
		return authService.me(user);
	}

	/** The user becomes the principal of the request and of the session; permissions become authorities. */
	private void storeInSession(CurrentUser user, HttpServletRequest request, HttpServletResponse response) {
		Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(user, null,
				user.permissions().stream().map(SimpleGrantedAuthority::new).toList());
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		SecurityContextHolder.setContext(context);
		securityContextRepository.saveContext(context, request, response);
	}

}
