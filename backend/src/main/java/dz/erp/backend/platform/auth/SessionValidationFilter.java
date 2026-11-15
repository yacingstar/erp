package dz.erp.backend.platform.auth;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import dz.erp.backend.platform.auth.AuthService.SessionStatus;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.web.ApiError;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Inside the Spring Security chain, after the session has been read and before the authorization decision.
 * <p>
 * For a logged-in request it re-checks (one small query, {@link AuthService#checkSession}):
 * <ul>
 *   <li>user still active, tenant still ACTIVE with a valid subscription. If not, the session is destroyed and the
 *       request continues as ANONYMOUS: a protected URL then gets 401 (JSON) from the entry point; the login URL
 *       still works so the person can log in again;</li>
 *   <li>the current company (if one is selected) still active and still accessible to the user. If not, the user
 *       stays logged in but WITHOUT a current company (no company = no permission): the SPA sees
 *       {@code currentCompany: null} in /me and asks the user to pick a company again;</li>
 *   <li>the user has a temporary password (must_change_password, set when a manager created the user or reset the
 *       password): only {@link #ALLOWED_DURING_PASSWORD_CHANGE} may be called; any other request gets
 *       403 PASSWORD_CHANGE_REQUIRED (read from the database at each request, so it ends the moment the password is
 *       changed).</li>
 * </ul>
 * Effect: deactivating a user or suspending a tenant kills their sessions at their very next request.
 * Not a Spring bean on purpose (Spring Boot would also register it as a plain servlet filter).
 */
class SessionValidationFilter extends OncePerRequestFilter {

	/**
	 * "METHOD path" a user with a temporary password may call: change it, who am I, log out (handled earlier in the
	 * chain by the logout filter, listed for clarity), the CSRF token and the interface language (the page's language
	 * switch).
	 */
	static final Set<String> ALLOWED_DURING_PASSWORD_CHANGE = Set.of("GET /api/auth/me", "POST /api/auth/change-password",
			"POST /api/auth/logout", "GET /api/auth/csrf", "PUT /api/auth/me/language");

	/** Writes a JSON error answer (the same writer as the security configuration's 401 / 403). */
	interface ErrorWriter {

		void write(HttpServletResponse response, int status, ApiError error) throws IOException;

	}

	private final AuthService authService;

	private final SecurityContextRepository securityContextRepository;

	private final ErrorWriter errorWriter;

	SessionValidationFilter(AuthService authService, SecurityContextRepository securityContextRepository,
			ErrorWriter errorWriter) {
		this.authService = authService;
		this.securityContextRepository = securityContextRepository;
		this.errorWriter = errorWriter;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
			SessionStatus status = authService.checkSession(user);
			switch (status.check()) {
				case VALID -> {
				}
				case COMPANY_LOST -> dropCurrentCompany(user, request, response);
				case INVALID -> endSession(request);
			}
			if (status.passwordChangeRequired() && !allowedDuringPasswordChange(request)) {
				errorWriter.write(response, HttpServletResponse.SC_FORBIDDEN, ApiError.of("PASSWORD_CHANGE_REQUIRED",
						"Choisissez d'abord votre mot de passe (mot de passe temporaire)."));
				return;
			}
		}
		chain.doFilter(request, response);
	}

	static boolean allowedDuringPasswordChange(HttpServletRequest request) {
		String path = request.getRequestURI().substring(request.getContextPath().length());
		return ALLOWED_DURING_PASSWORD_CHANGE.contains(request.getMethod() + " " + path);
	}

	private static void endSession(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();                        // deleted from spring_session, cookie expired
		}
		SecurityContextHolder.clearContext();
	}

	/** Same user, no company, no permission; saved in the session so the next requests see it too. */
	private void dropCurrentCompany(CurrentUser user, HttpServletRequest request, HttpServletResponse response) {
		CurrentUser withoutCompany = CurrentUser.withoutCompany(user.userId(), user.tenantId(), user.isOwner());
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(withoutCompany, null, List.of()));
		SecurityContextHolder.setContext(context);
		securityContextRepository.saveContext(context, request, response);
	}

}
