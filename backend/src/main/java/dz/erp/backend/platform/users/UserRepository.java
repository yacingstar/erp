package dz.erp.backend.platform.users;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL of user management (users, their accesses, roles and role permissions), JdbcClient. Every method runs inside
 * the caller's transaction, as the current tenant: Row-Level Security only ever shows that tenant's rows, so every
 * query here is tenant-wide; restricting to the companies a manager may manage is the service's job.
 */
@Repository
class UserRepository {

	record UserRow(long id, String fullName, String phone, String email, String language, boolean owner,
			boolean active, boolean mustChangePassword, Instant lockedUntil, Instant lastLoginAt, Instant createdAt,
			Instant updatedAt) {

		boolean lockedAt(Instant now) {
			return lockedUntil != null && lockedUntil.isAfter(now);
		}

	}

	record AccessRow(long id, long userId, long companyId, String companyName, Long depotId, String depotCode,
			String depotName, long roleId, String roleName) {
	}

	record CompanyRow(long id, String name) {
	}

	record DepotRow(long id, long companyId, String code, String name, boolean active) {
	}

	record RoleRow(long id, String name, boolean system, String systemCode, boolean active, Instant updatedAt) {
	}

	private static final String USER_COLUMNS = """
			id, full_name, phone, email::text AS email, language, is_owner, active, must_change_password, locked_until,
			last_login_at, created_at, updated_at""";

	private static final String ACCESS_SELECT = """
			SELECT ua.id, ua.user_id, ua.company_id, c.legal_name AS company_name, ua.depot_id, d.code AS depot_code,
			       d.name AS depot_name, ua.role_id, r.name AS role_name
			  FROM user_access ua
			  JOIN company c ON c.id = ua.company_id
			  JOIN role r ON r.id = ua.role_id
			  LEFT JOIN depot d ON d.id = ua.depot_id
			""";

	private final JdbcClient jdbc;

	UserRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// ---------- locks ----------

	/** Serializes the "last active owner" checks of the tenant (two owners demoted at the same moment). */
	void lockOwners(long tenantId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("owners:" + tenantId).query().listOfRows();
	}

	// ---------- users ----------

	List<UserRow> users() {
		return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user ORDER BY full_name, id").query(this::mapUser).list();
	}

	Optional<UserRow> user(long id) {
		return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE id = ?").param(id).query(this::mapUser).optional();
	}

	/** The user row, locked until the end of the transaction (two managers changing the same user wait in turn). */
	Optional<UserRow> lockUser(long id) {
		return jdbc.sql("SELECT " + USER_COLUMNS + " FROM app_user WHERE id = ? FOR UPDATE")
			.param(id)
			.query(this::mapUser)
			.optional();
	}

	long countActiveOwners() {
		return jdbc.sql("SELECT count(*) FROM app_user WHERE is_owner AND active").query(Long.class).single();
	}

	/** A new user with a temporary password: must_change_password = TRUE. */
	long insertUser(long tenantId, String fullName, String phone, String email, String language, boolean owner,
			String passwordHash, long by) {
		return jdbc.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, email, password_hash, language, is_owner,
				                      must_change_password, created_by, updated_by)
				VALUES (?, ?, ?, ?, ?, ?, ?, TRUE, ?, ?) RETURNING id""")
			.params(tenantId, fullName, phone, email, passwordHash, language, owner, by, by)
			.query(Long.class)
			.single();
	}

	void updateUser(long id, String fullName, String phone, String email, String language, boolean owner, long by) {
		jdbc.sql("""
				UPDATE app_user SET full_name = ?, phone = ?, email = ?, language = ?, is_owner = ?,
				                    updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(fullName, phone, email, language, owner, by, id)
			.update();
	}

	void setActive(long id, boolean active, long by) {
		jdbc.sql("UPDATE app_user SET active = ?, updated_at = now(), updated_by = ? WHERE id = ?")
			.params(active, by, id)
			.update();
	}

	/** New temporary password: must change it at the next login; the lock is cleared too (a fresh start). */
	void resetPassword(long id, String passwordHash, long by) {
		jdbc.sql("""
				UPDATE app_user SET password_hash = ?, must_change_password = TRUE, failed_login_count = 0,
				                    locked_until = NULL, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(passwordHash, by, id)
			.update();
	}

	void unlock(long id, long by) {
		jdbc.sql("""
				UPDATE app_user SET failed_login_count = 0, locked_until = NULL, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(by, id)
			.update();
	}

	// ---------- accesses ----------

	List<AccessRow> accesses() {
		return jdbc.sql(ACCESS_SELECT + " ORDER BY c.legal_name, ua.company_id, d.code NULLS FIRST, ua.id")
			.query(this::mapAccess)
			.list();
	}

	List<AccessRow> accessesOf(long userId) {
		return jdbc.sql(ACCESS_SELECT + " WHERE ua.user_id = ? ORDER BY c.legal_name, ua.company_id, d.code NULLS FIRST, ua.id")
			.param(userId)
			.query(this::mapAccess)
			.list();
	}

	Optional<AccessRow> access(long id) {
		return jdbc.sql(ACCESS_SELECT + " WHERE ua.id = ?").param(id).query(this::mapAccess).optional();
	}

	/** Same user + company + depot (NULL = all depots) already exists, other than {@code exceptId}? */
	boolean accessExists(long userId, long companyId, Long depotId, Long exceptId) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM user_access
				                WHERE user_id = :user AND company_id = :company
				                  AND depot_id IS NOT DISTINCT FROM :depot
				                  AND (:except IS NULL OR id <> :except))""")
			.param("user", userId)
			.param("company", companyId)
			.param("depot", depotId, Types.BIGINT)
			.param("except", exceptId, Types.BIGINT)
			.query(Boolean.class)
			.single();
	}

	/** created_* / updated_* (V22): now and the logged-in manager. */
	long insertAccess(long tenantId, long userId, long companyId, Long depotId, long roleId) {
		Long author = currentUserId();
		return jdbc.sql("""
				INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id, created_by, updated_by)
				VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id""")
			.params(tenantId, userId, companyId, depotId, roleId, author, author)
			.query(Long.class)
			.single();
	}

	void updateAccess(long id, long companyId, Long depotId, long roleId) {
		jdbc.sql("""
				UPDATE user_access SET company_id = ?, depot_id = ?, role_id = ?, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(companyId, depotId, roleId, currentUserId(), id)
			.update();
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

	void deleteAccess(long id) {
		jdbc.sql("DELETE FROM user_access WHERE id = ?").param(id).update();
	}

	// ---------- companies, depots ----------

	List<CompanyRow> activeCompanies() {
		return jdbc.sql("SELECT id, legal_name AS name FROM company WHERE active ORDER BY legal_name, id")
			.query(CompanyRow.class)
			.list();
	}

	List<DepotRow> depots() {
		return jdbc.sql("SELECT id, company_id, code, name, active FROM depot ORDER BY code, id")
			.query(DepotRow.class)
			.list();
	}

	Optional<DepotRow> depot(long id) {
		return jdbc.sql("SELECT id, company_id, code, name, active FROM depot WHERE id = ?")
			.param(id)
			.query(DepotRow.class)
			.optional();
	}

	/**
	 * The permission codes of a user's roles, per ACTIVE company where the user has access (a company without any
	 * permission is listed with an empty set). Unknown codes are returned as they are (the caller filters).
	 */
	Map<Long, Set<String>> permissionsByCompany(long userId) {
		Map<Long, Set<String>> result = new HashMap<>();
		jdbc.sql("""
				SELECT ua.company_id, rp.permission
				  FROM user_access ua
				  JOIN company c ON c.id = ua.company_id AND c.active
				  LEFT JOIN role_permission rp ON rp.role_id = ua.role_id
				 WHERE ua.user_id = ?""")
			.param(userId)
			.query((RowCallbackHandler) rs -> {
				Set<String> codes = result.computeIfAbsent(rs.getLong("company_id"), id -> new TreeSet<>());
				String code = rs.getString("permission");
				if (code != null) {
					codes.add(code);
				}
			});
		return result;
	}

	// ---------- roles ----------

	List<RoleRow> roles() {
		return jdbc.sql("""
				SELECT id, name, is_system, system_code, active, updated_at FROM role
				 ORDER BY is_system DESC, name, id""")
			.query(this::mapRole)
			.list();
	}

	Optional<RoleRow> role(long id) {
		return jdbc.sql("SELECT id, name, is_system, system_code, active, updated_at FROM role WHERE id = ?")
			.param(id)
			.query(this::mapRole)
			.optional();
	}

	/**
	 * The role, locked: {@code FOR UPDATE} by archive / edit, {@code FOR SHARE} by "give this role to a user", so an
	 * archive and an assignment of the same role never pass their checks at the same moment.
	 */
	Optional<RoleRow> lockRole(long id, boolean exclusive) {
		return jdbc.sql("SELECT id, name, is_system, system_code, active, updated_at FROM role WHERE id = ? FOR "
				+ (exclusive ? "UPDATE" : "SHARE"))
			.param(id)
			.query(this::mapRole)
			.optional();
	}

	/** Role id → its permission codes (sorted). */
	Map<Long, Set<String>> rolePermissions() {
		Map<Long, Set<String>> result = new HashMap<>();
		jdbc.sql("SELECT role_id, permission FROM role_permission")
			.query((RowCallbackHandler) rs -> {
				result.computeIfAbsent(rs.getLong("role_id"), id -> new TreeSet<>()).add(rs.getString("permission"));
			});
		return result;
	}

	Set<String> permissionsOf(long roleId) {
		return new TreeSet<>(jdbc.sql("SELECT permission FROM role_permission WHERE role_id = ?")
			.param(roleId)
			.query(String.class)
			.list());
	}

	/** Role id → number of distinct users who have it in at least one access row. */
	Map<Long, Long> roleUserCounts() {
		Map<Long, Long> result = new HashMap<>();
		jdbc.sql("SELECT role_id, count(DISTINCT user_id) AS users FROM user_access GROUP BY role_id")
			.query((RowCallbackHandler) rs -> {
				result.put(rs.getLong("role_id"), rs.getLong("users"));
			});
		return result;
	}

	/** The users who have this role in at least one access row. */
	List<Long> usersWithRole(long roleId) {
		return jdbc.sql("SELECT DISTINCT user_id FROM user_access WHERE role_id = ? ORDER BY user_id")
			.param(roleId)
			.query(Long.class)
			.list();
	}

	/** The companies where this role is given to someone. */
	Set<Long> companiesOfRole(long roleId) {
		return new TreeSet<>(jdbc.sql("SELECT DISTINCT company_id FROM user_access WHERE role_id = ?")
			.param(roleId)
			.query(Long.class)
			.list());
	}

	boolean roleNameExists(String name, Long exceptId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM role WHERE name = :name AND (:except IS NULL OR id <> :except))")
			.param("name", name)
			.param("except", exceptId, Types.BIGINT)
			.query(Boolean.class)
			.single();
	}

	long insertRole(long tenantId, String name, long by) {
		return jdbc.sql("""
				INSERT INTO role (tenant_id, name, is_system, created_by, updated_by)
				VALUES (?, ?, FALSE, ?, ?) RETURNING id""")
			.params(tenantId, name, by, by)
			.query(Long.class)
			.single();
	}

	void updateRoleName(long id, String name, long by) {
		jdbc.sql("UPDATE role SET name = ?, updated_at = now(), updated_by = ? WHERE id = ?").params(name, by, id).update();
	}

	void setRoleActive(long id, boolean active, long by) {
		jdbc.sql("UPDATE role SET active = ?, updated_at = now(), updated_by = ? WHERE id = ?")
			.params(active, by, id)
			.update();
	}

	/** The role's permission set becomes exactly {@code codes}. */
	void replacePermissions(long tenantId, long roleId, Collection<String> codes) {
		jdbc.sql("DELETE FROM role_permission WHERE role_id = ?").param(roleId).update();
		for (String code : new TreeSet<>(codes)) {
			jdbc.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, ?)")
				.params(tenantId, roleId, code)
				.update();
		}
	}

	// ---------- mapping ----------

	private UserRow mapUser(ResultSet rs, int rowNum) throws SQLException {
		return new UserRow(rs.getLong("id"), rs.getString("full_name"), rs.getString("phone"), rs.getString("email"),
				rs.getString("language"), rs.getBoolean("is_owner"), rs.getBoolean("active"),
				rs.getBoolean("must_change_password"), instant(rs, "locked_until"), instant(rs, "last_login_at"),
				instant(rs, "created_at"), instant(rs, "updated_at"));
	}

	private AccessRow mapAccess(ResultSet rs, int rowNum) throws SQLException {
		return new AccessRow(rs.getLong("id"), rs.getLong("user_id"), rs.getLong("company_id"),
				rs.getString("company_name"), rs.getObject("depot_id", Long.class), rs.getString("depot_code"),
				rs.getString("depot_name"), rs.getLong("role_id"), rs.getString("role_name"));
	}

	private RoleRow mapRole(ResultSet rs, int rowNum) throws SQLException {
		return new RoleRow(rs.getLong("id"), rs.getString("name"), rs.getBoolean("is_system"),
				rs.getString("system_code"), rs.getBoolean("active"), instant(rs, "updated_at"));
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return value == null ? null : value.toInstant();
	}

}
