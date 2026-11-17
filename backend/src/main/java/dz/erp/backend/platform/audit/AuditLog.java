package dz.erp.backend.platform.audit;

import java.util.Map;

import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.tenant.TenantContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes one row of audit_log (BLUEPRINT "Audit": user, time, record, old → new values as JSONB). audit_log is
 * insert-only (V11). The row is written in the caller's transaction ({@code MANDATORY}): if the change rolls back, its
 * audit row rolls back with it.
 * <p>
 * {@code company_id} (V23): {@link #recordForCompany} for a change of one company, {@link #record} for a TENANT-level
 * change (users, roles: company_id NULL). Who may read which rows: {@link AuditJournal}.
 * <p>
 * RULE: never put a password, a password hash or a session id in the values.
 */
@Component
public class AuditLog {

	private final JdbcClient jdbc;

	private final JsonMapper json;

	AuditLog(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/**
	 * A TENANT-level change (company_id NULL): users, roles.
	 *
	 * @param entityType the table, e.g. "app_user", "role"
	 * @param action     what happened, e.g. "USER_CREATE"
	 * @param oldValues  before the change (null for a creation); may contain null values
	 * @param newValues  after the change (null for a removal)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(String entityType, long entityId, String action, Map<String, ?> oldValues,
			Map<String, ?> newValues) {
		recordForCompany(null, entityType, entityId, action, oldValues, newValues);
	}

	/**
	 * A change of ONE company ({@code companyId}; null = tenant-level, like {@link #record}).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recordForCompany(Long companyId, String entityType, long entityId, String action,
			Map<String, ?> oldValues, Map<String, ?> newValues) {
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		jdbc.sql("""
				INSERT INTO audit_log (tenant_id, company_id, user_id, entity_type, entity_id, action, old_values,
				                       new_values)
				VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))""")
			.params(TenantContext.require().value(), companyId, userId, entityType, entityId, action,
					toJson(oldValues), toJson(newValues))
			.update();
	}

	private String toJson(Map<String, ?> values) {
		return values == null ? null : json.writeValueAsString(values);
	}

}
