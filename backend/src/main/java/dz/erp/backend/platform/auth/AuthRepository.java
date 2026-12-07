package dz.erp.backend.platform.auth;

import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL of the login / session code (JdbcClient, raw SQL). Every method must be called inside a transaction.
 * <ul>
 *   <li>{@link #findForLogin} and {@link #recordLoginResult} call SECURITY DEFINER functions: they work before the
 *       tenant is known;</li>
 *   <li>all other methods are plain queries filtered by Row-Level Security: call them inside
 *       {@code TenantContext.runAs(tenant)} (they only ever see the user's own tenant).</li>
 * </ul>
 */
@Repository
class AuthRepository {

	record LoginRow(long userId, long tenantId, String passwordHash, boolean userActive, String tenantStatus,
			LocalDate subscriptionEndsOn, int failedLoginCount, OffsetDateTime lockedUntil) {
	}

	/**
	 * @param companyOk the session's current company is still active and still accessible to the user (always
	 *                  true when no company is selected)
	 */
	record StatusRow(boolean userActive, String tenantStatus, LocalDate subscriptionEndsOn, boolean companyOk,
			boolean mustChangePassword) {
	}

	record UserRow(long id, String fullName, String phone, String email, String language, boolean owner,
			boolean mustChangePassword) {
	}

	record TenantRow(long id, String name, LocalDate subscriptionEndsOn) {
	}

	record CompanyRow(long id, String legalName, String tradeName, String currency) {
	}

	record DepotRow(long id, String code, String name) {
	}

	/** One row per (access row, permission of its role); permission is null for a role without permissions. */
	record AccessRow(Long depotId, String permission) {
	}

	private final JdbcClient jdbc;

	AuthRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// ---------- before the tenant is known (SECURITY DEFINER functions) ----------

	Optional<LoginRow> findForLogin(String login) {
		return jdbc.sql("""
				SELECT user_id, tenant_id, password_hash, user_active, tenant_status,
				       subscription_ends_on, failed_login_count, locked_until
				  FROM auth_find_user(?)
				""")
			.param(login)
			.query((rs, rowNum) -> new LoginRow(rs.getLong("user_id"), rs.getLong("tenant_id"),
					rs.getString("password_hash"), rs.getBoolean("user_active"), rs.getString("tenant_status"),
					rs.getObject("subscription_ends_on", LocalDate.class), rs.getInt("failed_login_count"),
					rs.getObject("locked_until", OffsetDateTime.class)))
			.optional();
	}

	void recordLoginResult(long userId, boolean success) {
		jdbc.sql("SELECT auth_record_login_result(?, ?)").param(userId).param(success).query().listOfRows();
	}

	// ---------- inside the user's tenant (RLS) ----------

	/**
	 * The per-request check, in ONE query: user active? tenant status and subscription? and, if a company is
	 * selected ({@code companyId} not null), is that company still active and still accessible (owner: any active
	 * company of the tenant; others: at least one user_access row in it)?
	 */
	Optional<StatusRow> status(long userId, Long companyId) {
		return jdbc.sql("""
				SELECT u.active, t.status, t.subscription_ends_on, u.must_change_password,
				       (:companyId IS NULL OR EXISTS (
				           SELECT 1 FROM company c
				            WHERE c.id = :companyId
				              AND c.active
				              AND (u.is_owner
				                   OR EXISTS (SELECT 1 FROM user_access ua
				                               WHERE ua.company_id = c.id AND ua.user_id = u.id)))) AS company_ok
				  FROM app_user u
				  JOIN tenant t ON t.id = u.tenant_id
				 WHERE u.id = :userId
				""")
			.param("userId", userId)
			.param("companyId", companyId, Types.BIGINT)       // typed, so a NULL is sent as a bigint NULL
			.query((rs, rowNum) -> new StatusRow(rs.getBoolean("active"), rs.getString("status"),
					rs.getObject("subscription_ends_on", LocalDate.class), rs.getBoolean("company_ok"),
					rs.getBoolean("must_change_password")))
			.optional();
	}

	Optional<String> passwordHash(long userId) {
		return jdbc.sql("SELECT password_hash FROM app_user WHERE id = ?").param(userId).query(String.class).optional();
	}

	/** Until when the account is locked (empty = not locked, or the lock was cleared by a successful login). */
	Optional<Instant> lockedUntil(long userId) {
		return jdbc.sql("SELECT locked_until FROM app_user WHERE id = ?")
			.param(userId)
			.query((rs, rowNum) -> Optional.ofNullable(rs.getObject("locked_until", OffsetDateTime.class))
				.map(OffsetDateTime::toInstant))
			.single();
	}

	/**
	 * The user changes their own password: they are also the author of the change (updated_by). A temporary password
	 * (must_change_password, set by a manager) is now replaced by their own: the flag goes back to FALSE.
	 */
	void updatePassword(long userId, String passwordHash) {
		jdbc.sql("""
				UPDATE app_user SET password_hash = ?, must_change_password = FALSE, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(passwordHash, userId, userId)
			.update();
	}

	/**
	 * The user changes their own interface language ('fr', 'ar' or 'en', also checked by the column's CHECK).
	 * Nothing is written when it is already that language (login sends it every time: no needless updated_at).
	 */
	void updateLanguage(long userId, String language) {
		jdbc.sql("UPDATE app_user SET language = ?, updated_at = now(), updated_by = ? WHERE id = ? AND language <> ?")
			.params(language, userId, userId, language)
			.update();
	}

	Optional<UserRow> user(long userId) {
		return jdbc.sql("""
				SELECT id, full_name, phone, email, language, is_owner, must_change_password FROM app_user WHERE id = ?""")
			.param(userId)
			.query((rs, rowNum) -> new UserRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("phone"),
					rs.getString("email"), rs.getString("language"), rs.getBoolean("is_owner"),
					rs.getBoolean("must_change_password")))
			.optional();
	}

	Optional<TenantRow> tenant(long tenantId) {
		return jdbc.sql("SELECT id, name, subscription_ends_on FROM tenant WHERE id = ?")
			.param(tenantId)
			.query((rs, rowNum) -> new TenantRow(rs.getLong("id"), rs.getString("name"),
					rs.getObject("subscription_ends_on", LocalDate.class)))
			.optional();
	}

	/** All active companies of the tenant (for the owner). */
	List<CompanyRow> activeCompanies() {
		return jdbc.sql("""
				SELECT id, legal_name, trade_name, currency
				  FROM company
				 WHERE active
				 ORDER BY legal_name, id
				""")
			.query(CompanyRow.class)
			.list();
	}

	/** Active companies where the user has at least one access row. */
	List<CompanyRow> activeCompaniesOf(long userId) {
		return jdbc.sql("""
				SELECT c.id, c.legal_name, c.trade_name, c.currency
				  FROM company c
				 WHERE c.active
				   AND EXISTS (SELECT 1 FROM user_access ua WHERE ua.company_id = c.id AND ua.user_id = ?)
				 ORDER BY c.legal_name, c.id
				""")
			.param(userId)
			.query(CompanyRow.class)
			.list();
	}

	Optional<CompanyRow> activeCompany(long companyId) {
		return jdbc.sql("SELECT id, legal_name, trade_name, currency FROM company WHERE id = ? AND active")
			.param(companyId)
			.query(CompanyRow.class)
			.optional();
	}

	List<DepotRow> activeDepots(long companyId) {
		return jdbc.sql("SELECT id, code, name FROM depot WHERE company_id = ? AND active ORDER BY code, id")
			.param(companyId)
			.query(DepotRow.class)
			.list();
	}

	List<AccessRow> access(long userId, long companyId) {
		return jdbc.sql("""
				SELECT ua.depot_id, rp.permission
				  FROM user_access ua
				  LEFT JOIN role_permission rp ON rp.role_id = ua.role_id
				 WHERE ua.user_id = ?
				   AND ua.company_id = ?
				""")
			.param(userId)
			.param(companyId)
			.query((rs, rowNum) -> new AccessRow(rs.getObject("depot_id", Long.class), rs.getString("permission")))
			.list();
	}

}
