package dz.erp.backend.platform.onboarding;

import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;

import dz.erp.backend.shared.time.AlgeriaTime;

/**
 * Command-line tool run by the ERP owner (platform operator) on the server to create a new client tenant:
 * <pre>
 * java -jar backend.jar onboard-tenant --name "Démo Grossiste" --company "Démo Grossiste SARL" \
 *      --owner-name "Karim B." --owner-phone 0550000001 [--owner-email k@example.dz] --subscription-until 2027-12-31  *      [--max-users 5] [--max-depots 2]
 * </pre>
 * <ul>
 *   <li>No Spring context: no web server, no Flyway, no Hibernate. Plain JDBC, ONE transaction (all or nothing).</li>
 *   <li>Connects as the OWNER role (same credentials as Flyway: ERP_DB_OWNER_USER / ERP_DB_OWNER_PASSWORD, dev
 *       defaults erp / erp) to ERP_DB_URL (dev default jdbc:postgresql://localhost:5432/erp), then works as
 *       erp_admin (see {@link TenantOnboarding} and V12).</li>
 *   <li>Prints the owner's random password ONCE; only its bcrypt hash is stored.</li>
 * </ul>
 * Exit code: 0 = done, 1 = failed (nothing created), 2 = wrong options.
 */
public final class OnboardingCli {

	/** First program argument that selects this tool instead of the web application (see BackendApplication). */
	public static final String COMMAND = "onboard-tenant";

	record DbSettings(String url, String user, String password) {

		static DbSettings fromEnvironment(Map<String, String> env) {
			if (production(env)) {
				// in the production container (SPRING_PROFILES_ACTIVE=prod) there is no default: all three are required
				java.util.List<String> missing = java.util.stream.Stream.of("ERP_DB_URL", "ERP_DB_OWNER_USER",
						"ERP_DB_OWNER_PASSWORD").filter(name -> env.getOrDefault(name, "").isBlank()).toList();
				if (!missing.isEmpty()) {
					throw new IllegalArgumentException("profile prod: missing environment variable(s) "
							+ String.join(", ", missing) + " (deploy/.env)");
				}
			}
			return new DbSettings(env.getOrDefault("ERP_DB_URL", "jdbc:postgresql://localhost:5432/erp"),
					env.getOrDefault("ERP_DB_OWNER_USER", "erp"),          // DEV-ONLY defaults, like application.yaml
					env.getOrDefault("ERP_DB_OWNER_PASSWORD", "erp"));
		}

		/** SPRING_PROFILES_ACTIVE contains "prod" (the backend container of deploy/compose.prod.yaml). */
		static boolean production(Map<String, String> env) {
			return java.util.Arrays.stream(env.getOrDefault("SPRING_PROFILES_ACTIVE", "").split(","))
				.anyMatch(profile -> profile.strip().equals("prod"));
		}

	}

	private OnboardingCli() {
	}

	public static void main(String[] args) {
		DbSettings db;
		try {
			db = DbSettings.fromEnvironment(System.getenv());
		}
		catch (IllegalArgumentException ex) {
			System.err.println("Error: " + ex.getMessage());
			System.exit(2);
			return;
		}
		System.exit(run(args, db, System.out, System.err));
	}

	static int run(String[] args, DbSettings db, PrintStream out, PrintStream err) {
		OnboardingRequest request;
		try {
			request = OnboardingRequest.parse(args, AlgeriaTime.today());
		}
		catch (IllegalArgumentException ex) {
			err.println("Error: " + ex.getMessage());
			err.println(OnboardingRequest.USAGE);
			return 2;
		}

		try (Connection connection = DriverManager.getConnection(db.url(), db.user(), db.password())) {
			connection.setAutoCommit(false);
			try {
				TenantOnboarding.Result result = new TenantOnboarding(connection)
					.onboard(request, AlgeriaTime.today().getYear());
				connection.commit();
				print(request, result, out);
				return 0;
			}
			catch (RuntimeException | SQLException ex) {
				connection.rollback();
				err.println("Onboarding FAILED, nothing was created (rolled back): " + rootMessage(ex));
				return 1;
			}
		}
		catch (SQLException ex) {
			err.println("Onboarding FAILED: cannot use the database " + db.url() + " as " + db.user() + ": "
					+ rootMessage(ex));
			return 1;
		}
	}

	private static void print(OnboardingRequest request, TenantOnboarding.Result result, PrintStream out) {
		out.println("Onboarding OK (one transaction, committed).");
		out.println("  Tenant  : " + request.tenantName() + " (id " + result.tenantId() + "), subscription until "
				+ request.subscriptionUntil());
		out.println("  Limits  : users " + OnboardingRequest.limitText(request.maxUsers()) + ", depots "
				+ OnboardingRequest.limitText(request.maxDepots()));
		out.println("  Company : " + request.companyName() + " (id " + result.companyId() + ")");
		out.println("  Depot   : " + TenantOnboarding.MAIN_DEPOT_CODE + " - Dépôt principal (id " + result.depotId() + ")");
		out.println("  Roles   : " + String.join(", ", result.roles()));
		out.println("  Data    : TVA19 / TVA9 / EXO, units PCS / KG / L / M, price levels Gros (default) / Demi-gros / "
				+ "Détail, customer COMPTOIR, cash account CAISSE, " + TenantOnboarding.DOCUMENT_SEQUENCES.size()
				+ " numbering series for " + result.year());
		out.println();
		out.println("Owner login (shown ONCE: give it to the owner now; only a bcrypt hash is stored):");
		out.println("  Phone   : " + result.ownerPhone());
		out.println("  Email   : " + (result.ownerEmail() == null ? "-" : result.ownerEmail()));
		out.println("  Password: " + result.ownerPassword());
	}

	static String rootMessage(Throwable ex) {
		Throwable root = ex;
		while (root.getCause() != null && root.getCause() != root) {
			root = root.getCause();
		}
		return root.getMessage();
	}

}
