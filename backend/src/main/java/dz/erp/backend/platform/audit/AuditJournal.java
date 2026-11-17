package dz.erp.backend.platform.audit;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads audit_log for the screen « Journal d'audit » (platform.audit.view). Read-only; RLS keeps the rows inside the
 * current tenant. Newest first.
 * <p>
 * WHO SEES WHICH ROWS (V23, audit_log.company_id; read from the database at each request, like the user management):
 * <ul>
 *   <li>an OWNER sees every row of the tenant;</li>
 *   <li>anyone else sees the rows of the companies where one of their roles has platform.audit.view (the company of a
 *       price, a document, a payment, an import, an access...);</li>
 *   <li>and the TENANT-level rows (company_id NULL: users, roles, the platform's TENANT_UPDATE) only if they have
 *       platform.audit.view in EVERY active company of the tenant: such a change can concern any company (a user may
 *       work in several, a role is given everywhere), so only someone who may audit all of them sees it. In a tenant
 *       with one company, a Gérant therefore sees everything, as before.</li>
 * </ul>
 * The options (entity types, actions, users) are computed on the visible rows only.
 * <p>
 * Filters (all optional): user, entity type (the table: product, sales_document...), entity id, action, period
 * (Algiers days, default = the current month, at most {@link Period#MAX_DAYS} days). Rows written by the platform CLI
 * (TENANT_UPDATE) have no user.
 */
@Service
@Transactional(readOnly = true)
public class AuditJournal {

	/** One row, with the old / new values as JSON objects (never a secret: rule of {@link AuditLog}). */
	public record Entry(long id, Instant at, Long userId, String userName, Long companyId, String companyName,
			String entityType, long entityId, String action, JsonNode oldValues, JsonNode newValues) {
	}

	/** The rows the current user may read: everything (owner), or some companies (+ maybe the tenant-level rows). */
	private record Visibility(boolean all, List<Long> companies, boolean tenantLevel) {

		/** SQL condition on audit_log "a" (params "visibleCompanies", "tenantLevel"). */
		String condition() {
			return all ? "TRUE" : "(a.company_id = ANY(:visibleCompanies) OR (a.company_id IS NULL AND :tenantLevel))";
		}

		void bind(Map<String, Object> params) {
			if (!all) {
				params.put("visibleCompanies", SqlArrays.bigint(companies));
				params.put("tenantLevel", tenantLevel);
			}
		}

	}

	public record Filter(Long userId, String entityType, Long entityId, String action, LocalDate from, LocalDate to) {
	}

	/** What the filters offer: the entity types and actions present, the users who wrote rows. */
	public record Options(List<String> entityTypes, List<String> actions, List<UserOption> users) {
	}

	public record UserOption(long id, String name) {
	}

	private final JdbcClient jdbc;

	private final JsonMapper json;

	AuditJournal(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	public PageResponse<Entry> list(Filter filter, int page, int size) {
		Period period = Period.of(filter.from(), filter.to());
		Map<String, Object> params = new HashMap<>();
		Visibility visibility = visibility();
		StringBuilder where = new StringBuilder(" WHERE a.at >= :start AND a.at < :end AND " + visibility.condition());
		visibility.bind(params);
		params.put("start", period.startInstant());
		params.put("end", period.endInstant());
		if (filter.userId() != null) {
			where.append(" AND a.user_id = :user");
			params.put("user", filter.userId());
		}
		if (filter.entityType() != null) {
			where.append(" AND a.entity_type = :entityType");
			params.put("entityType", filter.entityType());
		}
		if (filter.entityId() != null) {
			where.append(" AND a.entity_id = :entityId");
			params.put("entityId", filter.entityId());
		}
		if (filter.action() != null) {
			where.append(" AND a.action = :action");
			params.put("action", filter.action());
		}
		long total = jdbc.sql("SELECT COUNT(*) FROM audit_log a" + where).params(params).query(Long.class).single();
		params.put("limit", size);
		params.put("offset", (long) page * size);
		List<Entry> items = jdbc.sql("""
				SELECT a.id, a.at, a.user_id, u.full_name, a.company_id, c.legal_name AS company_name, a.entity_type,
				       a.entity_id, a.action, a.old_values::text AS old_values, a.new_values::text AS new_values
				  FROM audit_log a
				  LEFT JOIN app_user u ON u.tenant_id = a.tenant_id AND u.id = a.user_id
				  LEFT JOIN company c ON c.tenant_id = a.tenant_id AND c.id = a.company_id""" + where + """

				 ORDER BY a.at DESC, a.id DESC LIMIT :limit OFFSET :offset""")
			.params(params)
			.query((rs, i) -> new Entry(rs.getLong("id"), rs.getTimestamp("at").toInstant(),
					rs.getObject("user_id", Long.class), rs.getString("full_name"),
					rs.getObject("company_id", Long.class), rs.getString("company_name"), rs.getString("entity_type"),
					rs.getLong("entity_id"), rs.getString("action"), parse(rs.getString("old_values")),
					parse(rs.getString("new_values"))))
			.list();
		int pages = size == 0 ? 0 : (int) ((total + size - 1) / size);
		return new PageResponse<>(items, page, size, total, pages);
	}

	public Options options() {
		Visibility visibility = visibility();
		Map<String, Object> params = new HashMap<>();
		visibility.bind(params);
		String visible = " WHERE " + visibility.condition();
		List<String> types = jdbc.sql("SELECT DISTINCT entity_type FROM audit_log a" + visible + " ORDER BY 1")
			.params(params).query(String.class).list();
		List<String> actions = jdbc.sql("SELECT DISTINCT action FROM audit_log a" + visible + " ORDER BY 1")
			.params(params).query(String.class).list();
		List<UserOption> users = jdbc.sql("SELECT u.id, u.full_name FROM app_user u"
				+ " WHERE EXISTS (SELECT 1 FROM audit_log a WHERE a.tenant_id = u.tenant_id AND a.user_id = u.id AND "
				+ visibility.condition() + ")"
				+ " ORDER BY u.full_name, u.id")
			.params(params)
			.query((rs, i) -> new UserOption(rs.getLong("id"), rs.getString("full_name")))
			.list();
		return new Options(types, actions, users);
	}

	/** The rule of the class comment, for the logged-in user, read from the database (not from the session). */
	private Visibility visibility() {
		long userId = CurrentUserContext.require().userId();
		boolean owner = jdbc.sql("SELECT is_owner FROM app_user WHERE id = ?").param(userId).query(Boolean.class)
			.optional().orElse(false);
		if (owner) {
			return new Visibility(true, List.of(), true);
		}
		List<Long> companies = jdbc.sql("""
				SELECT DISTINCT ua.company_id
				  FROM user_access ua
				  JOIN company c ON c.id = ua.company_id AND c.active
				  JOIN role_permission rp ON rp.role_id = ua.role_id AND rp.permission = ?
				 WHERE ua.user_id = ?""")
			.params(Permission.AUDIT_VIEW.code(), userId)
			.query(Long.class)
			.list();
		long activeCompanies = jdbc.sql("SELECT COUNT(*) FROM company WHERE active").query(Long.class).single();
		return new Visibility(false, companies, !companies.isEmpty() && companies.size() == activeCompanies);
	}

	private JsonNode parse(String text) {
		return text == null ? null : json.readTree(text);
	}

}
