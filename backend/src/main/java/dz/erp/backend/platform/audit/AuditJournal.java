package dz.erp.backend.platform.audit;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads audit_log for the screen « Journal d'audit » (platform.audit.view). Read-only; RLS keeps the rows inside the
 * current tenant (audit_log has no company column: the tenant's companies share one journal). Newest first.
 * <p>
 * Filters (all optional): user, entity type (the table: product, sales_document...), entity id, action, period
 * (Algiers days, default = the current month, at most {@link Period#MAX_DAYS} days). Rows written by the platform CLI
 * (TENANT_UPDATE) have no user.
 */
@Service
@Transactional(readOnly = true)
public class AuditJournal {

	/** One row, with the old / new values as JSON objects (never a secret: rule of {@link AuditLog}). */
	public record Entry(long id, Instant at, Long userId, String userName, String entityType, long entityId,
			String action, JsonNode oldValues, JsonNode newValues) {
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
		StringBuilder where = new StringBuilder(" WHERE a.at >= :start AND a.at < :end");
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
				SELECT a.id, a.at, a.user_id, u.full_name, a.entity_type, a.entity_id, a.action,
				       a.old_values::text AS old_values, a.new_values::text AS new_values
				  FROM audit_log a
				  LEFT JOIN app_user u ON u.tenant_id = a.tenant_id AND u.id = a.user_id""" + where + """

				 ORDER BY a.at DESC, a.id DESC LIMIT :limit OFFSET :offset""")
			.params(params)
			.query((rs, i) -> new Entry(rs.getLong("id"), rs.getTimestamp("at").toInstant(),
					rs.getObject("user_id", Long.class), rs.getString("full_name"), rs.getString("entity_type"),
					rs.getLong("entity_id"), rs.getString("action"), parse(rs.getString("old_values")),
					parse(rs.getString("new_values"))))
			.list();
		int pages = size == 0 ? 0 : (int) ((total + size - 1) / size);
		return new PageResponse<>(items, page, size, total, pages);
	}

	public Options options() {
		List<String> types = jdbc.sql("SELECT DISTINCT entity_type FROM audit_log ORDER BY 1").query(String.class).list();
		List<String> actions = jdbc.sql("SELECT DISTINCT action FROM audit_log ORDER BY 1").query(String.class).list();
		List<UserOption> users = jdbc.sql("""
				SELECT u.id, u.full_name FROM app_user u
				 WHERE EXISTS (SELECT 1 FROM audit_log a WHERE a.tenant_id = u.tenant_id AND a.user_id = u.id)
				 ORDER BY u.full_name, u.id""")
			.query((rs, i) -> new UserOption(rs.getLong("id"), rs.getString("full_name")))
			.list();
		return new Options(types, actions, users);
	}

	private JsonNode parse(String text) {
		return text == null ? null : json.readTree(text);
	}

}
