package dz.erp.backend.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** The login rate limit rules (report 25), with a clock the test moves forward. No Spring, no database. */
class LoginRateLimiterTests {

	/** A clock that only moves when the test says so. */
	private static final class TestClock extends Clock {

		private Instant now = Instant.parse("2026-11-17T08:00:00Z");

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public java.time.ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

	}

	private final TestClock clock = new TestClock();

	private final LoginRateLimiter limiter = new LoginRateLimiter(10, 10, Duration.ofMinutes(5), clock);

	@Test
	void tenFailuresFromOneIpBlockTheEleventhUntilTheOldestLeavesTheWindow() {
		for (int i = 0; i < 10; i++) {
			assertThat(limiter.blocked("203.0.113.5", "05500000" + (10 + i))).as("attempt %d", i + 1).isEmpty();
			limiter.recordFailure("203.0.113.5", "05500000" + (10 + i));      // 10 DIFFERENT logins, one IP
			clock.advance(Duration.ofSeconds(10));
		}
		// 11th attempt, 100 s after the first failure: wait until the first one is 5 min old = 200 s
		assertThat(limiter.blocked("203.0.113.5", "0550000099")).contains(Duration.ofSeconds(200));
		// another IP is not concerned
		assertThat(limiter.blocked("203.0.113.6", "0550000099")).isEmpty();
		clock.advance(Duration.ofSeconds(200));
		assertThat(limiter.blocked("203.0.113.5", "0550000099")).isEmpty();
	}

	@Test
	void tenFailuresOnOneLoginBlockItFromEveryIpAndTheSpellingDoesNotMatter() {
		for (int i = 0; i < 10; i++) {
			limiter.recordFailure("198.51.100." + i, "0550 12 34 56");          // 10 IPs, one login
		}
		// the same login typed another way (+213 form, dashes): same key (LoginIdentifiers.normalizeLogin)
		assertThat(limiter.blocked("198.51.100.200", "+213-550-12-34-56")).contains(Duration.ofMinutes(5));
		assertThat(limiter.blocked("198.51.100.200", "0550123457")).isEmpty();
	}

	@Test
	void onlyFailuresCountAndASuccessClearsTheLoginButNotTheIp() {
		// 20 cashiers of one shop behind one public IP all log in: no failure, nothing blocked
		for (int i = 0; i < 20; i++) {
			assertThat(limiter.blocked("192.0.2.10", "05600000" + (10 + i))).isEmpty();
			limiter.recordSuccess("05600000" + (10 + i));
		}
		for (int i = 0; i < 9; i++) {
			limiter.recordFailure("192.0.2.10", "0560000099");
		}
		limiter.recordSuccess("0560000099");                                // the right password at last
		limiter.recordFailure("192.0.2.10", "0560000099");
		assertThat(limiter.blocked("192.0.2.11", "0560000099")).as("login counter restarted at 0").isEmpty();
		assertThat(limiter.blocked("192.0.2.10", "0560000050")).as("the IP still has its 10 failures").isPresent();
	}

	@Test
	void aWaitIsNeverShorterThanOneSecond() {
		for (int i = 0; i < 10; i++) {
			limiter.recordFailure("192.0.2.20", "x@example.dz");
		}
		clock.advance(Duration.ofMinutes(5).minusMillis(300));
		assertThat(limiter.blocked("192.0.2.20", "y@example.dz")).contains(Duration.ofSeconds(1));
	}

}
