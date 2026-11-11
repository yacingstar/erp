package dz.erp.backend.platform.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the REAL onboarding CLI ({@link OnboardingCli#run}) against the test container, as its owner role (the
 * container superuser, like "erp" in dev), and reads what it printed.
 */
public final class OnboardingTestSupport {

	public record Outcome(int exitCode, String out, String err) {
	}

	public record Onboarded(long tenantId, long companyId, String phone, String password, String out) {
	}

	private static final Pattern TENANT_ID = Pattern.compile("Tenant {2}: .* \\(id (\\d+)\\)");

	private static final Pattern COMPANY_ID = Pattern.compile("Company : .* \\(id (\\d+)\\)");

	private static final Pattern PASSWORD = Pattern.compile("Password: (\\S+)");

	private static final Pattern PHONE = Pattern.compile("Phone {3}: (\\S+)");

	private OnboardingTestSupport() {
	}

	public static Outcome run(PostgreSQLContainer postgres, String... args) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		int code = OnboardingCli.run(args,
				new OnboardingCli.DbSettings(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()),
				new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
		return new Outcome(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
	}

	/** Onboards a tenant (subscription until 2099-12-31) and returns the ids and the printed owner password. */
	public static Onboarded onboard(PostgreSQLContainer postgres, String tenantName, String ownerPhone,
			String ownerEmail) {
		List<String> args = new ArrayList<>(List.of("--name", tenantName, "--company", tenantName + " SARL",
				"--owner-name", "Owner of " + tenantName, "--owner-phone", ownerPhone,
				"--subscription-until", "2099-12-31"));
		if (ownerEmail != null) {
			args.add("--owner-email=" + ownerEmail);
		}
		Outcome outcome = run(postgres, args.toArray(String[]::new));
		assertThat(outcome.exitCode()).as("onboarding failed: %s", outcome.err()).isZero();
		return new Onboarded(Long.parseLong(find(TENANT_ID, outcome.out())), Long.parseLong(find(COMPANY_ID, outcome.out())),
				find(PHONE, outcome.out()), find(PASSWORD, outcome.out()), outcome.out());
	}

	private static String find(Pattern pattern, String text) {
		Matcher matcher = pattern.matcher(text);
		assertThat(matcher.find()).as("'%s' not found in:%n%s", pattern, text).isTrue();
		return matcher.group(1);
	}

}
