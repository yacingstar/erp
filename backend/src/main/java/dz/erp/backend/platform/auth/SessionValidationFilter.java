package dz.erp.backend.platform.auth;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import dz.erp.backend.shared.security.CurrentUser;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Inside the Spring Security chain, after the session has been read and before the authorization decision.
 * <p>
 * For a logged-in request it re-checks (one small query) that the user is still active and the tenant still ACTIVE
 * with a valid subscription. If not, the session is destroyed and the request continues as ANONYMOUS: a protected
 * URL then gets 401 (JSON) from the entry point; the login URL still works so the person can log in again.
 * <p>
 * Effect: deactivating a user or suspending a tenant kills their sessions at their very next request.
 * Not a Spring bean on purpose (Spring Boot would also register it as a plain servlet filter).
 */
class SessionValidationFilter extends OncePerRequestFilter {

	private final AuthService authService;

	SessionValidationFilter(AuthService authService) {
		this.authService = authService;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user
				&& !authService.isStillAllowed(user)) {
			HttpSession session = request.getSession(false);
			if (session != null) {
				session.invalidate();                        // deleted from spring_session, cookie expired
			}
			SecurityContextHolder.clearContext();
		}
		chain.doFilter(request, response);
	}

}
