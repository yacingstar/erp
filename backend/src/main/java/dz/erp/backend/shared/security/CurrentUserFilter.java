package dz.erp.backend.shared.security;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Servlet filter placed right AFTER the Spring Security filter chain (see {@link CurrentUserFilterConfiguration}).
 * <p>
 * When Spring Security has authenticated the request (the session holds a {@link CurrentUser}), the rest of the
 * request (controllers, services, repositories) runs inside {@link CurrentUserContext#callAs}, i.e. with
 * {@code CurrentUserContext.current()} = that user and {@code TenantContext.current()} = the user's tenant.
 * Every transaction started by the request therefore runs as that tenant (RLS).
 * <p>
 * Anonymous requests (login, CSRF token) pass through without any user or tenant.
 */
public class CurrentUserFilter extends OncePerRequestFilter {

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !authentication.isAuthenticated()
				|| !(authentication.getPrincipal() instanceof CurrentUser user)) {
			chain.doFilter(request, response);
			return;
		}
		try {
			CurrentUserContext.callAs(user, () -> {
				chain.doFilter(request, response);
				return null;
			});
		}
		catch (IOException | ServletException | RuntimeException | Error ex) {
			throw ex;
		}
		catch (Exception ex) {                        // cannot happen: doFilter throws only the types above
			throw new ServletException(ex);
		}
	}

}
