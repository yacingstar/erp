package dz.erp.backend.platform.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Login rate limit (BLUEPRINT "Pending hardening", report 25), in the application: no new dependency, no proxy rule.
 * <ul>
 *   <li>Counts the FAILED login attempts (any answer other than 200: wrong password, unknown login, locked...) in a
 *       sliding window ({@code erp.login-rate-limit.window}, 5 min), per client IP and per login (normalized phone /
 *       email).</li>
 *   <li>When either key already has {@code max-failures-per-ip} / {@code -per-login} (10) failures in the window, the
 *       next attempt is refused BEFORE the password is checked: 429 TOO_MANY_ATTEMPTS with Retry-After = seconds until
 *       the oldest failure leaves the window.</li>
 *   <li>Only failures count, so 20 cashiers of the same shop (one public IP behind the 4G / ADSL box) can all log in
 *       at 8:00; an attacker trying passwords is stopped after 10. A successful login clears the counter of its login
 *       (not of its IP: an attacker with one valid account must not reset the IP counter).</li>
 *   <li>The client IP is {@code request.getRemoteAddr()}: in production Tomcat's RemoteIpValve sets it from
 *       X-Forwarded-For ONLY when the request comes from Caddy (server.forward-headers-strategy + internal-proxies,
 *       application-prod.yaml), and Caddy replaces any X-Forwarded-For sent by the client. So it can't be faked.</li>
 *   <li>Complements the per-account lock (5 wrong passwords → 15 min, auth_record_login_result): the lock protects one
 *       account, this protects the server (bcrypt costs CPU) and stops guessing across many accounts from one IP.</li>
 * </ul>
 * In memory: one backend instance (one VPS); a restart forgets the counters (acceptable: the account lock is in the
 * database). Memory is bounded: keys whose failures all left the window are removed.
 */
@Component
class LoginRateLimiter {

	/** Above this number of keys, expired ones are removed at the next failure (memory stays small). */
	private static final int CLEANUP_ABOVE = 10_000;

	private final int maxPerIp;

	private final int maxPerLogin;

	private final Duration window;

	private final Clock clock;

	private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

	@Autowired
	LoginRateLimiter(@Value("${erp.login-rate-limit.max-failures-per-ip:10}") int maxPerIp,
			@Value("${erp.login-rate-limit.max-failures-per-login:10}") int maxPerLogin,
			@Value("${erp.login-rate-limit.window:5m}") Duration window) {
		this(maxPerIp, maxPerLogin, window, Clock.systemUTC());
	}

	LoginRateLimiter(int maxPerIp, int maxPerLogin, Duration window, Clock clock) {
		this.maxPerIp = maxPerIp;
		this.maxPerLogin = maxPerLogin;
		this.window = window;
		this.clock = clock;
	}

	/** Empty = the attempt may go on; otherwise how long to wait (at least 1 s). */
	Optional<Duration> blocked(String ip, String login) {
		Instant now = clock.instant();
		Duration wait = max(waitFor(ipKey(ip), maxPerIp, now), waitFor(loginKey(login), maxPerLogin, now));
		return Optional.ofNullable(wait);
	}

	void recordFailure(String ip, String login) {
		Instant now = clock.instant();
		add(ipKey(ip), now);
		add(loginKey(login), now);
		if (failures.size() > CLEANUP_ABOVE) {
			removeExpired(now);
		}
	}

	/** A successful login: its login starts again from 0 (its IP does not). */
	void recordSuccess(String login) {
		failures.remove(loginKey(login));
	}

	private Duration waitFor(String key, int max, Instant now) {
		Deque<Instant> times = failures.get(key);
		if (times == null) {
			return null;
		}
		synchronized (times) {
			prune(times, now);
			if (times.size() < max) {
				return null;
			}
			// the attempt becomes possible when enough failures have left the window
			Iterator<Instant> it = times.iterator();
			Instant oldestThatMustLeave = it.next();
			for (int i = 0; i < times.size() - max; i++) {
				oldestThatMustLeave = it.next();
			}
			Duration wait = Duration.between(now, oldestThatMustLeave.plus(window));
			return wait.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : wait;
		}
	}

	private void add(String key, Instant now) {
		Deque<Instant> times = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
		synchronized (times) {
			prune(times, now);
			times.addLast(now);
			// never more than needed to decide (the limit) + a little: bounded memory per key
			while (times.size() > Math.max(maxPerIp, maxPerLogin) + 1) {
				times.removeFirst();
			}
		}
	}

	private void prune(Deque<Instant> times, Instant now) {
		Instant limit = now.minus(window);
		while (!times.isEmpty() && !times.peekFirst().isAfter(limit)) {
			times.removeFirst();
		}
	}

	private void removeExpired(Instant now) {
		failures.entrySet().removeIf(entry -> {
			synchronized (entry.getValue()) {
				prune(entry.getValue(), now);
				return entry.getValue().isEmpty();
			}
		});
	}

	private static Duration max(Duration a, Duration b) {
		if (a == null) {
			return b;
		}
		return b == null || a.compareTo(b) >= 0 ? a : b;
	}

	private static String ipKey(String ip) {
		return "ip:" + (ip == null ? "?" : ip);
	}

	private static String loginKey(String login) {
		return "login:" + LoginIdentifiers.normalizeLogin(login);
	}

}
