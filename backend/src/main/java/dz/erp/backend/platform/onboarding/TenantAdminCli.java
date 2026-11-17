package dz.erp.backend.platform.onboarding;

import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.platform.onboarding.OnboardingCli.DbSettings;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The platform operator's commands to look after existing tenants (same security path as {@code onboard-tenant}:
 * the owner role's connection, then {@code SET LOCAL ROLE erp_admin}, ONE transaction):
 * <pre>
 * java -jar backend.jar update-tenant --tenant-id 10 [--subscription-until 2028-12-31] [--status ACTIVE|SUSPENDED]
 *                                     [--max-users 5|unlimited] [--max-depots 2|unlimited] [--plan PRO]
 * java -jar backend.jar list-tenants
 * </pre>
 * <ul>
 *   <li>update-tenant: {@code set_config('app.tenant_id', id, true)} makes RLS show that tenant only; erp_admin may
 *       update only the plan columns of it (V18 column grant). Prints old → new, writes one audit_log row
 *       (TENANT_UPDATE, user_id NULL = the platform). A limit lower than the current usage is accepted with a
 *       warning: nobody is deactivated, but nothing more can be added.</li>
 *   <li>list-tenants: read-only. The tenants come from {@code platform_list_tenants()} (SECURITY DEFINER); the
 *       active users / depots of each tenant are counted as erp_admin under RLS (one tenant at a time).</li>
 * </ul>
 * Exit code: 0 = done, 1 = failed (nothing changed), 2 = wrong options.
 */
public final class TenantAdminCli {

	public static final String UPDATE_COMMAND = "update-tenant";

	public static final String LIST_COMMAND = "list-tenants";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private TenantAdminCli() {
	}

	public static void main(String command, String[] options) {
		DbSettings db;
		try {
			db = DbSettings.fromEnvironment(System.getenv());
		}
		catch (IllegalArgumentException ex) {
			System.err.println("Error: " + ex.getMessage());
			System.exit(2);
			return;
		}
		int code = UPDATE_COMMAND.equals(command) ? updateTenant(options, db, System.out, System.err)
				: listTenants(options, db, System.out, System.err);
		System.exit(code);
	}

	/** Current values of the plan columns of one tenant + its usage. */
	record TenantRow(long id, String name, String plan, String status, LocalDate subscriptionEndsOn, Integer maxUsers,
			Integer maxDepots, long activeUsers, long activeDepots) {
	}

	// ---------- update-tenant ----------

	static int updateTenant(String[] args, DbSettings db, PrintStream out, PrintStream err) {
		TenantUpdateRequest request;
		try {
			request = TenantUpdateRequest.parse(args);
		}
		catch (IllegalArgumentException ex) {
			err.println("Error: " + ex.getMessage());
			err.println(TenantUpdateRequest.USAGE);
			return 2;
		}
		try (Connection connection = DriverManager.getConnection(db.url(), db.user(), db.password())) {
			connection.setAutoCommit(false);
			try {
				JdbcClient jdbc = asAdmin(connection);
				useTenant(jdbc, request.tenantId());
				TenantRow before = tenant(jdbc, request.tenantId())
					.orElseThrow(() -> new IllegalStateException("tenant " + request.tenantId() + " not found"));

				Map<String, Object> oldValues = new LinkedHashMap<>();
				Map<String, Object> newValues = new LinkedHashMap<>();
				List<String> sets = new ArrayList<>();
				List<Object> params = new ArrayList<>();
				if (request.subscriptionUntil() != null) {
					change(oldValues, newValues, sets, params, "subscription_ends_on",
							before.subscriptionEndsOn().toString(), request.subscriptionUntil(),
							request.subscriptionUntil().toString());
				}
				if (request.status() != null) {
					change(oldValues, newValues, sets, params, "status", before.status(), request.status(),
							request.status());
				}
				if (request.plan() != null) {
					change(oldValues, newValues, sets, params, "plan", before.plan(), request.plan(), request.plan());
				}
				if (request.maxUsers() != null) {
					Integer value = request.maxUsers().orElse(null);
					change(oldValues, newValues, sets, params, "max_users", before.maxUsers(), value, value);
				}
				if (request.maxDepots() != null) {
					Integer value = request.maxDepots().orElse(null);
					change(oldValues, newValues, sets, params, "max_depots", before.maxDepots(), value, value);
				}
				params.add(request.tenantId());
				int updated = jdbc.sql("UPDATE tenant SET " + String.join(", ", sets) + ", updated_at = now() WHERE id = ?")
					.params(params)
					.update();
				if (updated != 1) {
					throw new IllegalStateException("tenant " + request.tenantId() + " not updated");
				}
				jdbc.sql("""
						INSERT INTO audit_log (tenant_id, user_id, entity_type, entity_id, action, old_values, new_values)
						VALUES (?, NULL, 'tenant', ?, 'TENANT_UPDATE', CAST(? AS jsonb), CAST(? AS jsonb))""")
					.params(request.tenantId(), request.tenantId(), JSON.writeValueAsString(oldValues),
							JSON.writeValueAsString(newValues))
					.update();
				TenantRow after = tenant(jdbc, request.tenantId()).orElseThrow();
				connection.commit();
				printUpdate(before, after, oldValues, newValues, out);
				return 0;
			}
			catch (RuntimeException | SQLException ex) {
				connection.rollback();
				err.println("update-tenant FAILED, nothing was changed (rolled back): " + OnboardingCli.rootMessage(ex));
				return 1;
			}
		}
		catch (SQLException ex) {
			err.println("update-tenant FAILED: cannot use the database " + db.url() + " as " + db.user() + ": "
					+ OnboardingCli.rootMessage(ex));
			return 1;
		}
	}

	/** {@code column = ?} with its value; old / new values for the printout and the audit row. */
	private static void change(Map<String, Object> oldValues, Map<String, Object> newValues, List<String> sets,
			List<Object> params, String column, Object oldValue, Object sqlValue, Object newValue) {
		sets.add(column + " = ?");
		params.add(sqlValue);
		oldValues.put(column, oldValue);
		newValues.put(column, newValue);
	}

	private static void printUpdate(TenantRow before, TenantRow after, Map<String, Object> oldValues,
			Map<String, Object> newValues, PrintStream out) {
		out.println("update-tenant OK (one transaction, committed): " + after.name() + " (id " + after.id() + ")");
		for (String column : newValues.keySet()) {
			out.println("  " + column + ": " + text(oldValues.get(column)) + " -> " + text(newValues.get(column)));
		}
		out.println("  users : " + usage(after.activeUsers(), after.maxUsers()) + " active");
		out.println("  depots: " + usage(after.activeDepots(), after.maxDepots()) + " active");
		if (after.maxUsers() != null && after.activeUsers() > after.maxUsers()) {
			out.println("WARNING: " + after.activeUsers() + " active users > limit " + after.maxUsers()
					+ ": nobody is deactivated, but no user can be added or reactivated until some are deactivated.");
		}
		if (after.maxDepots() != null && after.activeDepots() > after.maxDepots()) {
			out.println("WARNING: " + after.activeDepots() + " active depots > limit " + after.maxDepots()
					+ ": no depot can be added or unarchived until some are archived.");
		}
		if (before.subscriptionEndsOn().isBefore(AlgeriaTime.today())
				&& !after.subscriptionEndsOn().isBefore(AlgeriaTime.today())) {
			out.println("Note: the subscription was expired; the users can log in again.");
		}
	}

	// ---------- list-tenants ----------

	static int listTenants(String[] args, DbSettings db, PrintStream out, PrintStream err) {
		if (args.length > 0) {
			err.println("Error: list-tenants takes no option (got " + String.join(" ", args) + ")");
			err.println("Usage: list-tenants");
			return 2;
		}
		try (Connection connection = DriverManager.getConnection(db.url(), db.user(), db.password())) {
			connection.setAutoCommit(false);
			try {
				JdbcClient jdbc = asAdmin(connection);
				List<Long> ids = jdbc.sql("SELECT id FROM platform_list_tenants()").query(Long.class).list();
				List<TenantRow> tenants = new ArrayList<>();
				for (long id : ids) {
					useTenant(jdbc, id);
					tenant(jdbc, id).ifPresent(tenants::add);
				}
				connection.rollback();                    // read-only: nothing to keep
				printList(tenants, out);
				return 0;
			}
			catch (RuntimeException | SQLException ex) {
				connection.rollback();
				err.println("list-tenants FAILED: " + OnboardingCli.rootMessage(ex));
				return 1;
			}
		}
		catch (SQLException ex) {
			err.println("list-tenants FAILED: cannot use the database " + db.url() + " as " + db.user() + ": "
					+ OnboardingCli.rootMessage(ex));
			return 1;
		}
	}

	private static void printList(List<TenantRow> tenants, PrintStream out) {
		String format = "%-6s %-30s %-10s %-10s %-18s %-14s %-14s%n";
		out.printf(format, "ID", "NAME", "STATUS", "PLAN", "SUBSCRIPTION END", "USERS/MAX", "DEPOTS/MAX");
		LocalDate today = AlgeriaTime.today();
		for (TenantRow t : tenants) {
			String end = t.subscriptionEndsOn() + (t.subscriptionEndsOn().isBefore(today) ? " EXPIRED" : "");
			out.printf(format, t.id(), t.name(), t.status(), t.plan(), end, usage(t.activeUsers(), t.maxUsers()),
					usage(t.activeDepots(), t.maxDepots()));
		}
		out.println(tenants.size() + " tenant(s).");
	}

	// ---------- shared ----------

	/** From here the transaction runs as erp_admin (until COMMIT / ROLLBACK). */
	private static JdbcClient asAdmin(Connection connection) {
		JdbcClient jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
		jdbc.sql("SET LOCAL ROLE " + TenantOnboarding.ADMIN_ROLE).update();
		String current = jdbc.sql("SELECT current_user").query(String.class).single();
		if (!TenantOnboarding.ADMIN_ROLE.equals(current)) {
			throw new IllegalStateException("expected to run as " + TenantOnboarding.ADMIN_ROLE + ", running as " + current);
		}
		return jdbc;
	}

	/** RLS now shows this tenant's rows only (transaction-local, like the app's TenantAwareJpaTransactionManager). */
	private static void useTenant(JdbcClient jdbc, long tenantId) {
		jdbc.sql("SELECT set_config('app.tenant_id', ?, true)").param(Long.toString(tenantId)).query().listOfRows();
	}

	/** The CURRENT tenant's row (RLS) and usage, or empty if that tenant does not exist. */
	private static Optional<TenantRow> tenant(JdbcClient jdbc, long tenantId) {
		return jdbc.sql("""
				SELECT t.id, t.name, t.plan, t.status, t.subscription_ends_on, t.max_users, t.max_depots,
				       (SELECT count(*) FROM app_user u WHERE u.active) AS active_users,
				       (SELECT count(*) FROM depot d WHERE d.active)    AS active_depots
				  FROM tenant t
				 WHERE t.id = ?""")
			.param(tenantId)
			.query((rs, i) -> new TenantRow(rs.getLong("id"), rs.getString("name"), rs.getString("plan"),
					rs.getString("status"), rs.getObject("subscription_ends_on", LocalDate.class),
					rs.getObject("max_users", Integer.class), rs.getObject("max_depots", Integer.class),
					rs.getLong("active_users"), rs.getLong("active_depots")))
			.optional();
	}

	/** "3/5" or "3/unlimited". */
	private static String usage(long current, Integer max) {
		return current + "/" + (max == null ? CliOptions.UNLIMITED : max);
	}

	private static String text(Object value) {
		return value == null ? CliOptions.UNLIMITED : value.toString();
	}

}
