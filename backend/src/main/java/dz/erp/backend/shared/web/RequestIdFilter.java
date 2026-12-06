package dz.erp.backend.shared.web;

import java.io.IOException;
import java.security.SecureRandom;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an id (12 characters, e.g. {@code K7Q2M9XA4TZB}), the "reference" a user can give to support.
 * <ul>
 *   <li>A NEW id for every request, never taken from an incoming header (a client could fake or reuse one).</li>
 *   <li>Put in the logging MDC as {@code requestId}: every log line of the request carries it (dev pattern, prod
 *       JSON). Kept as the request attribute {@link #ATTRIBUTE} for the /error page (the MDC is cleared by then).</li>
 *   <li>Sent back in the response header {@code X-Request-Id}, set BEFORE the rest of the chain runs, so it is there
 *       even when a later filter commits the response early (401, 403...).</li>
 *   <li>After the chain: ONE INFO line per /api request (method, path without query string, status, duration);
 *       nothing for /api/health (uptime monitor) and /actuator (Docker healthcheck), they would flood the logs.</li>
 *   <li>An exception that escapes the whole chain (thrown in a filter) is logged ONCE with its stack trace, then
 *       rethrown (Tomcat answers it through /error, see {@link ApiErrorAttributes}).</li>
 * </ul>
 * Registered before every other filter of ours, and before Spring Session / Spring Security
 * ({@link RequestIdFilterConfiguration}).
 */
public class RequestIdFilter extends OncePerRequestFilter {

	/** Request attribute holding the id (a String). */
	public static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".ID";

	/** MDC key, also the field name in the JSON logs. */
	public static final String MDC_KEY = "requestId";

	public static final String HEADER = "X-Request-Id";

	private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

	private static final int LENGTH = 12;

	private static final Logger logger = LoggerFactory.getLogger(RequestIdFilter.class);

	private final SecureRandom random = new SecureRandom();

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String id = newId();
		request.setAttribute(ATTRIBUTE, id);
		response.setHeader(HEADER, id);
		MDC.put(MDC_KEY, id);
		long start = System.nanoTime();
		try {
			chain.doFilter(request, response);
			logRequest(request, response, start);
		}
		catch (IOException | ServletException | RuntimeException | Error ex) {
			logger.error("unhandled exception: {} {}", request.getMethod(), request.getRequestURI(), ex);
			throw ex;
		}
		finally {
			MDC.remove(MDC_KEY);
		}
	}

	/** The id of the current request (from the attribute), or null outside a request handled by this filter. */
	public static String currentId(HttpServletRequest request) {
		return request.getAttribute(ATTRIBUTE) instanceof String id ? id : null;
	}

	String newId() {
		char[] chars = new char[LENGTH];
		for (int i = 0; i < LENGTH; i++) {
			chars[i] = ALPHABET[random.nextInt(ALPHABET.length)];
		}
		return new String(chars);
	}

	private static void logRequest(HttpServletRequest request, HttpServletResponse response, long start) {
		String path = request.getRequestURI();                 // without the query string (it may hold search text)
		if (!path.startsWith("/api/") || path.equals("/api/health")) {
			return;
		}
		long ms = (System.nanoTime() - start) / 1_000_000;
		logger.info("{} {} {} {}ms", request.getMethod(), path, response.getStatus(), ms);
	}

}
