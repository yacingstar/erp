package dz.erp.backend.platform.plan;

import java.util.Map;

import dz.erp.backend.shared.tenant.TenantContext;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The limits of the client's plan (tenant.max_users / tenant.max_depots, V18; NULL = unlimited), set by the platform
 * CLI and enforced here:
 * <ul>
 *   <li>users: the ACTIVE app_user rows of the tenant. Creating or reactivating a user when they already reach the
 *       limit → 409 PLAN_LIMIT_REACHED {resource: USERS, current, max};</li>
 *   <li>depots: the ACTIVE depots of ALL the companies of the tenant. Creating or unarchiving a depot → 409
 *       PLAN_LIMIT_REACHED {resource: DEPOTS, current, max}.</li>
 * </ul>
 * A tenant-wide advisory lock makes two simultaneous creations run one after the other (the second one counts the
 * first one's row), like CompanyLocks does per company. Lowering a limit below the usage (CLI) deactivates nothing.
 */
@Service
public class PlanLimits {

	public enum Resource {
		USERS, DEPOTS
	}

	/** @param max null = unlimited */
	public record Usage(long current, Integer max) {
	}

	public record PlanUsage(String plan, Usage users, Usage depots) {
	}

	private final JdbcClient jdbc;

	PlanLimits(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** One more active user is about to exist: refused if the active users already reach max_users. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireUserSlot() {
		require(Resource.USERS);
	}

	/** One more active depot is about to exist: refused if the active depots already reach max_depots. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireDepotSlot() {
		require(Resource.DEPOTS);
	}

	/** Usage of the current tenant, for the screens ("Utilisateurs : 4 / 5"). */
	@Transactional(readOnly = true)
	public PlanUsage usage() {
		return jdbc.sql("""
				SELECT t.plan, t.max_users, t.max_depots,
				       (SELECT count(*) FROM app_user u WHERE u.active) AS users,
				       (SELECT count(*) FROM depot d WHERE d.active)    AS depots
				  FROM tenant t
				 WHERE t.id = ?""")
			.param(TenantContext.require().value())
			.query((rs, i) -> new PlanUsage(rs.getString("plan"),
					new Usage(rs.getLong("users"), rs.getObject("max_users", Integer.class)),
					new Usage(rs.getLong("depots"), rs.getObject("max_depots", Integer.class))))
			.single();
	}

	private void require(Resource resource) {
		long tenantId = TenantContext.require().value();
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("plan_" + resource + ":" + tenantId).query()
			.listOfRows();
		Usage usage = resource == Resource.USERS ? usage().users() : usage().depots();
		if (usage.max() != null && usage.current() >= usage.max()) {
			throw Errors.conflict("PLAN_LIMIT_REACHED",
					"Limite de votre abonnement atteinte (" + usage.current() + " / " + usage.max()
							+ "). Contactez le support pour l'augmenter.",
					Map.of("resource", resource.name(), "current", usage.current(), "max", usage.max()));
		}
	}

}
