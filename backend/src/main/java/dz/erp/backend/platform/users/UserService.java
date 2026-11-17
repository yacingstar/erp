package dz.erp.backend.platform.users;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import dz.erp.backend.platform.audit.AuditLog;
import dz.erp.backend.platform.auth.LoginIdentifiers;
import dz.erp.backend.platform.auth.TemporaryPasswords;
import dz.erp.backend.platform.auth.UserSessions;
import dz.erp.backend.platform.plan.PlanLimits;
import dz.erp.backend.platform.users.UserRepository.AccessRow;
import dz.erp.backend.platform.users.UserRepository.DepotRow;
import dz.erp.backend.platform.users.UserRepository.RoleRow;
import dz.erp.backend.platform.users.UserRepository.UserRow;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.tenant.TenantContext;
import dz.erp.backend.shared.web.Errors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The users of the tenant and their accesses (Paramètres > Utilisateurs, platform.users.manage).
 * <p>
 * Who may do what: see {@link ManagerRights}. Safety rules:
 * <ul>
 *   <li>only an owner creates / edits / deactivates an owner or gives / takes is_owner ({@code OWNER_ONLY});</li>
 *   <li>the last active owner can't be deactivated nor lose is_owner ({@code LAST_OWNER});</li>
 *   <li>nobody deactivates themself ({@code SELF_DEACTIVATION}), resets their own password here
 *       ({@code SELF_PASSWORD_RESET}: use change-password) or removes their own last access ({@code LAST_OWN_ACCESS});</li>
 *   <li>a non-owner manager works only in the companies where they have platform.users.manage
 *       ({@code COMPANY_NOT_MANAGEABLE}), and can't give a role with permissions they don't have there
 *       ({@code PERMISSION_ESCALATION});</li>
 *   <li>plan limit: creating / reactivating a user over tenant.max_users → {@code PLAN_LIMIT_REACHED}.</li>
 * </ul>
 * Sessions: permissions and depots live in the session (computed at login), so after any change of a user's
 * accesses, owner flag, deactivation or password reset, ALL that user's sessions are ended, AFTER the commit: the
 * next login reads the new rights. Every change writes one audit_log row (never a password or a hash).
 */
@Service
class UserService {

	private final UserRepository repository;

	private final ManagerRightsLoader rights;

	private final PlanLimits planLimits;

	private final AuditLog audit;

	private final UserSessions sessions;

	private final PasswordEncoder passwordEncoder;

	private final TransactionTemplate tx;

	private final TransactionTemplate readOnlyTx;

	UserService(UserRepository repository, ManagerRightsLoader rights, PlanLimits planLimits, AuditLog audit,
			UserSessions sessions, PasswordEncoder passwordEncoder, PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.rights = rights;
		this.planLimits = planLimits;
		this.audit = audit;
		this.sessions = sessions;
		this.passwordEncoder = passwordEncoder;
		this.tx = new TransactionTemplate(transactionManager);
		this.readOnlyTx = new TransactionTemplate(transactionManager);
		this.readOnlyTx.setReadOnly(true);
	}

	// ---------- reading ----------

	/**
	 * @param status    active (default) / archived (= inactive) / all
	 * @param companyId only users with an access in that company (null = no filter)
	 */
	List<UserDto.ListItem> list(String q, ArchiveFilter status, Long companyId) {
		return readOnlyTx.execute(s -> {
			ManagerRights me = rights.current();
			Map<Long, List<AccessRow>> accesses = repository.accesses().stream()
				.collect(Collectors.groupingBy(AccessRow::userId));
			Instant now = Instant.now();
			return repository.users().stream()
				.filter(u -> me.canSee(accesses.getOrDefault(u.id(), List.of())))
				.filter(u -> status.accepts(u.active()))
				.filter(u -> Specs.matches(q, u.fullName(), u.phone(), u.email()))
				.filter(u -> companyId == null || me.visibleAccesses(accesses.getOrDefault(u.id(), List.of())).stream()
					.anyMatch(a -> a.companyId() == companyId))
				.map(u -> {
					List<AccessRow> of = accesses.getOrDefault(u.id(), List.of());
					return new UserDto.ListItem(u.id(), u.fullName(), u.phone(), u.email(), u.language(), u.owner(),
							u.active(), u.lockedAt(now), u.mustChangePassword(), u.lastLoginAt(),
							me.canManageUser(u, of), me.visibleAccesses(of).stream().map(UserService::toDto).toList());
				})
				.toList();
		});
	}

	UserDto.Detail get(long id) {
		return readOnlyTx.execute(s -> detail(rights.current(), id));
	}

	/** The companies (and depots) the manager may give accesses in, and the active roles. */
	UserDto.Options options() {
		return readOnlyTx.execute(s -> {
			ManagerRights me = rights.current();
			Map<Long, List<DepotRow>> depots = repository.depots().stream()
				.filter(DepotRow::active)
				.collect(Collectors.groupingBy(DepotRow::companyId));
			List<UserDto.CompanyOption> companies = repository.activeCompanies().stream()
				.filter(c -> me.canManageCompany(c.id()))
				.map(c -> new UserDto.CompanyOption(c.id(), c.name(), depots.getOrDefault(c.id(), List.of()).stream()
					.map(d -> new UserDto.DepotOption(d.id(), d.code(), d.name()))
					.toList()))
				.toList();
			Map<Long, Set<String>> permissions = repository.rolePermissions();
			List<UserDto.RoleOption> roles = repository.roles().stream()
				.filter(RoleRow::active)
				.map(r -> new UserDto.RoleOption(r.id(), r.name(), r.system(),
						List.copyOf(permissions.getOrDefault(r.id(), Set.of()))))
				.toList();
			return new UserDto.Options(companies, roles);
		});
	}

	// ---------- the user ----------

	UserDto.Created create(UserDto.Request request) {
		Login login = login(request);
		boolean owner = Boolean.TRUE.equals(request.owner());
		String password = TemporaryPasswords.generate();
		long id = tx.execute(s -> {
			ManagerRights me = rights.current();
			if (owner && !me.owner()) {
				throw UserErrors.ownerOnly();
			}
			planLimits.requireUserSlot();
			long newId = loginUnique(() -> repository.insertUser(tenantId(), request.fullName(), login.phone(),
					login.email(), request.language(), owner, passwordEncoder.encode(password), me.userId()));
			audit.record("app_user", newId, "USER_CREATE", null, identity(repository.user(newId).orElseThrow()));
			return newId;
		});
		return new UserDto.Created(get(id), password);
	}

	UserDto.Detail update(long id, UserDto.Request request) {
		Login login = login(request);
		boolean owner = Boolean.TRUE.equals(request.owner());
		Boolean ownerChanged = tx.execute(s -> {
			ManagerRights me = rights.current();
			UserRow user = manageable(me, id);
			if (owner != user.owner()) {
				if (!me.owner()) {
					throw UserErrors.ownerOnly();
				}
				if (!owner) {
					requireAnotherActiveOwner(user);
				}
			}
			loginUnique(() -> {
				repository.updateUser(id, request.fullName(), login.phone(), login.email(), request.language(), owner,
						me.userId());
				return id;
			});
			UserRow after = repository.user(id).orElseThrow();
			if (!identity(user).equals(identity(after))) {
				audit.record("app_user", id, "USER_UPDATE", identity(user), identity(after));
			}
			return owner != user.owner();
		});
		if (Boolean.TRUE.equals(ownerChanged)) {
			sessions.endAll(id);                                   // is_owner = every permission: rights changed
		}
		return get(id);
	}

	UserDto.Detail deactivate(long id) {
		Boolean changed = tx.execute(s -> {
			ManagerRights me = rights.current();
			UserRow user = manageable(me, id);
			if (id == me.userId()) {
				throw UserErrors.selfDeactivation();
			}
			if (!user.active()) {
				return false;
			}
			requireAnotherActiveOwner(user);
			repository.setActive(id, false, me.userId());
			audit.record("app_user", id, "USER_DEACTIVATE", Map.of("active", true), Map.of("active", false));
			return true;
		});
		if (Boolean.TRUE.equals(changed)) {
			sessions.endAll(id);
		}
		return get(id);
	}

	UserDto.Detail reactivate(long id) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = manageable(me, id);
			if (user.active()) {
				return;
			}
			planLimits.requireUserSlot();
			repository.setActive(id, true, me.userId());
			audit.record("app_user", id, "USER_REACTIVATE", Map.of("active", false), Map.of("active", true));
		});
		return get(id);
	}

	/** A new temporary password (returned once), to change at the next login; all the user's sessions end. */
	UserDto.PasswordReset resetPassword(long id) {
		String password = TemporaryPasswords.generate();
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = manageable(me, id);
			if (id == me.userId()) {
				throw UserErrors.selfPasswordReset();
			}
			repository.resetPassword(id, passwordEncoder.encode(password), me.userId());
			// what changed, without any secret: the flag, and the lock that was cleared
			Map<String, Object> before = new LinkedHashMap<>();
			before.put("mustChangePassword", user.mustChangePassword());
			before.put("lockedUntil", user.lockedUntil() == null ? null : user.lockedUntil().toString());
			Map<String, Object> after = new LinkedHashMap<>();
			after.put("mustChangePassword", true);
			after.put("lockedUntil", null);
			audit.record("app_user", id, "USER_PASSWORD_RESET", before, after);
		});
		sessions.endAll(id);
		return new UserDto.PasswordReset(password);
	}

	/** Clears the lock after too many wrong passwords (locked_until and the counter). */
	UserDto.Detail unlock(long id) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = manageable(me, id);
			repository.unlock(id, me.userId());
			Map<String, Object> before = new LinkedHashMap<>();
			before.put("lockedUntil", user.lockedUntil() == null ? null : user.lockedUntil().toString());
			Map<String, Object> after = new LinkedHashMap<>();
			after.put("lockedUntil", null);
			audit.record("app_user", id, "USER_UNLOCK", before, after);
		});
		return get(id);
	}

	// ---------- accesses ----------

	UserDto.Detail addAccess(long userId, UserDto.AccessRequest request) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = visibleForAccess(me, userId);
			Checked access = checkAccess(me, user.id(), request, null);
			long accessId = repository.insertAccess(tenantId(), userId, access.companyId(), access.depotId(),
					access.roleId());
			audit.recordForCompany(access.companyId(), "user_access", accessId, "ACCESS_ADD", null,
					accessValues(repository.access(accessId).orElseThrow()));
		});
		sessions.endAll(userId);
		return get(userId);
	}

	UserDto.Detail updateAccess(long userId, long accessId, UserDto.AccessRequest request) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = visibleForAccess(me, userId);
			AccessRow before = accessOf(me, user.id(), accessId);
			Checked access = checkAccess(me, user.id(), request, accessId);
			repository.updateAccess(accessId, access.companyId(), access.depotId(), access.roleId());
			// moved to another company: the row concerns two companies, it is tenant-level (NULL)
			audit.recordForCompany(before.companyId() == access.companyId() ? before.companyId() : null,
					"user_access", accessId, "ACCESS_UPDATE", accessValues(before),
					accessValues(repository.access(accessId).orElseThrow()));
		});
		sessions.endAll(userId);
		return get(userId);
	}

	UserDto.Detail removeAccess(long userId, long accessId) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			UserRow user = visibleForAccess(me, userId);
			AccessRow before = accessOf(me, user.id(), accessId);
			if (userId == me.userId() && repository.accessesOf(userId).size() <= 1) {
				throw UserErrors.lastOwnAccess();
			}
			repository.deleteAccess(accessId);
			audit.recordForCompany(before.companyId(), "user_access", accessId, "ACCESS_REMOVE", accessValues(before),
					null);
		});
		sessions.endAll(userId);
		return get(userId);
	}

	// ---------- rules ----------

	/** Company / depot / role of an access, checked: manageable company, depot of it, active role, no escalation. */
	private record Checked(long companyId, Long depotId, long roleId) {
	}

	private Checked checkAccess(ManagerRights me, long userId, UserDto.AccessRequest request, Long exceptAccessId) {
		long companyId = request.companyId();
		if (repository.activeCompanies().stream().noneMatch(c -> c.id() == companyId)) {
			throw Errors.invalidReference("companyId", companyId);
		}
		if (!me.canManageCompany(companyId)) {
			throw UserErrors.companyNotManageable(companyId);
		}
		Long depotId = request.depotId();
		if (depotId != null) {
			DepotRow depot = repository.depot(depotId).orElse(null);
			if (depot == null || depot.companyId() != companyId || !depot.active()) {
				throw Errors.invalidReference("depotId", depotId);
			}
		}
		RoleRow role = repository.lockRole(request.roleId(), false).orElse(null);
		if (role == null || !role.active()) {
			throw Errors.invalidReference("roleId", request.roleId());
		}
		Set<String> missing = me.missingIn(companyId, repository.permissionsOf(role.id()));
		if (!me.owner() && !missing.isEmpty()) {
			throw UserErrors.escalation(missing);
		}
		if (repository.accessExists(userId, companyId, depotId, exceptAccessId)) {
			throw UserErrors.accessExists();
		}
		return new Checked(companyId, depotId, role.id());
	}

	/** The access row of this user, in a company the manager manages (else 404 / 403). */
	private AccessRow accessOf(ManagerRights me, long userId, long accessId) {
		AccessRow access = repository.access(accessId).filter(a -> a.userId() == userId).orElseThrow(Errors::notFound);
		if (!me.canManageCompany(access.companyId())) {
			throw UserErrors.companyNotManageable(access.companyId());
		}
		return access;
	}

	/** A user the manager may see; an owner's accesses are changed by an owner only. Locked row. */
	private UserRow visibleForAccess(ManagerRights me, long id) {
		UserRow user = visible(me, id);
		if (user.owner() && !me.owner()) {
			throw UserErrors.ownerOnly();
		}
		return user;
	}

	/** A user the manager may see AND change (identity, password, active). Locked row. */
	private UserRow manageable(ManagerRights me, long id) {
		UserRow user = visible(me, id);
		if (user.owner() && !me.owner()) {
			throw UserErrors.ownerOnly();
		}
		if (!me.canManageUser(user, repository.accessesOf(id))) {
			throw UserErrors.userNotManageable();
		}
		return user;
	}

	/** 404 for a user of another tenant (RLS) or one the manager may not see (company isolation). Locked row. */
	private UserRow visible(ManagerRights me, long id) {
		UserRow user = repository.lockUser(id).orElseThrow(Errors::notFound);
		if (!me.canSee(repository.accessesOf(id))) {
			throw Errors.notFound();
		}
		return user;
	}

	/** An active owner losing is_owner or being deactivated: another active owner must remain. */
	private void requireAnotherActiveOwner(UserRow user) {
		if (!user.owner() || !user.active()) {
			return;
		}
		repository.lockOwners(tenantId());
		if (repository.countActiveOwners() <= 1) {
			throw UserErrors.lastOwner();
		}
	}

	private UserDto.Detail detail(ManagerRights me, long id) {
		UserRow user = repository.user(id).orElseThrow(Errors::notFound);
		List<AccessRow> accesses = repository.accessesOf(id);
		if (!me.canSee(accesses)) {
			throw Errors.notFound();
		}
		return new UserDto.Detail(user.id(), user.fullName(), user.phone(), user.email(), user.language(), user.owner(),
				user.active(), user.lockedAt(Instant.now()), user.lockedUntil(), user.mustChangePassword(),
				user.lastLoginAt(), user.createdAt(), user.updatedAt(), me.canManageUser(user, accesses),
				user.id() == me.userId(), me.visibleAccesses(accesses).stream().map(UserService::toDto).toList());
	}

	// ---------- login (phone / e-mail) ----------

	private record Login(String phone, String email) {
	}

	/** Phone in +213 form and / or e-mail in lower case; at least one (it is the login). */
	private static Login login(UserDto.Request request) {
		String phone = null;
		if (request.phone() != null) {
			phone = LoginIdentifiers.normalizePhone(request.phone())
				.orElseThrow(() -> Errors.validation("phone", "numéro invalide (ex. 0550123456)"));
		}
		String email = request.email() == null ? null : LoginIdentifiers.normalizeEmail(request.email());
		if (phone == null && email == null) {
			throw Errors.validation("phone", "téléphone ou e-mail obligatoire");
		}
		return new Login(phone, email);
	}

	/** Phone and e-mail are unique in the whole system (all tenants): the database says which one is taken. */
	private static long loginUnique(Supplier<Long> write) {
		try {
			return write.get();
		}
		catch (DataIntegrityViolationException ex) {
			String message = String.valueOf(ex.getMostSpecificCause().getMessage());
			if (message.contains("app_user_phone_key")) {
				throw UserErrors.loginTaken("phone");
			}
			if (message.contains("app_user_email_key")) {
				throw UserErrors.loginTaken("email");
			}
			throw ex;
		}
	}

	// ---------- audit values (never a password or a hash) ----------

	private static Map<String, Object> identity(UserRow u) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("fullName", u.fullName());
		values.put("phone", u.phone());
		values.put("email", u.email());
		values.put("language", u.language());
		values.put("owner", u.owner());
		values.put("active", u.active());
		return values;
	}

	private static Map<String, Object> accessValues(AccessRow a) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("userId", a.userId());
		values.put("companyId", a.companyId());
		values.put("depotId", a.depotId());
		values.put("roleId", a.roleId());
		values.put("roleName", a.roleName());
		return values;
	}

	private static UserDto.Access toDto(AccessRow a) {
		return new UserDto.Access(a.id(), a.companyId(), a.companyName(), a.depotId(), a.depotCode(), a.depotName(),
				a.roleId(), a.roleName());
	}

	private static long tenantId() {
		return TenantContext.require().value();
	}

}
