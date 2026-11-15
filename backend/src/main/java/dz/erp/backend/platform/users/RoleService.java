package dz.erp.backend.platform.users;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.PermissionGroup;
import dz.erp.backend.platform.audit.AuditLog;
import dz.erp.backend.platform.auth.UserSessions;
import dz.erp.backend.platform.users.UserRepository.RoleRow;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.tenant.TenantContext;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Roles of the tenant (Paramètres > Rôles, platform.users.manage): the ready-made system roles (read-only, they can
 * be copied by the SPA into a new custom role) and the custom roles (create, edit, archive).
 * <ul>
 *   <li>permission codes must exist in the catalogue ({@link Permission}); unknown → VALIDATION_ERROR on
 *       {@code permissions};</li>
 *   <li>a non-owner can only add permissions they have themselves in the current company
 *       ({@code PERMISSION_ESCALATION}), and can't change a role given to someone in a company they don't manage
 *       ({@code ROLE_USED_ELSEWHERE});</li>
 *   <li>a role still given to someone can't be archived ({@code ROLE_IN_USE}); an archived role can't be given;</li>
 *   <li>changing a role's permissions ends the sessions of EVERY user who has that role (after the commit).</li>
 * </ul>
 */
@Service
class RoleService {

	private final UserRepository repository;

	private final ManagerRightsLoader rights;

	private final AuditLog audit;

	private final UserSessions sessions;

	private final TransactionTemplate tx;

	private final TransactionTemplate readOnlyTx;

	RoleService(UserRepository repository, ManagerRightsLoader rights, AuditLog audit, UserSessions sessions,
			PlatformTransactionManager transactionManager) {
		this.repository = repository;
		this.rights = rights;
		this.audit = audit;
		this.sessions = sessions;
		this.tx = new TransactionTemplate(transactionManager);
		this.readOnlyTx = new TransactionTemplate(transactionManager);
		this.readOnlyTx.setReadOnly(true);
	}

	/** The catalogue, grouped in the order of {@link PermissionGroup}, codes in the order of {@link Permission}. */
	static List<RoleDto.PermissionGroupDto> catalogue() {
		return Arrays.stream(PermissionGroup.values())
			.map(group -> new RoleDto.PermissionGroupDto(group.name(), Arrays.stream(Permission.values())
				.filter(p -> p.group() == group)
				.map(p -> new RoleDto.PermissionDto(p.code(), p.descriptionFr(), p.descriptionAr()))
				.toList()))
			.toList();
	}

	List<RoleDto.Role> list(ArchiveFilter status) {
		return readOnlyTx.execute(s -> {
			Map<Long, Set<String>> permissions = repository.rolePermissions();
			Map<Long, Long> users = repository.roleUserCounts();
			return repository.roles().stream()
				.filter(r -> status.accepts(r.active()))
				.map(r -> toDto(r, permissions.getOrDefault(r.id(), Set.of()), users.getOrDefault(r.id(), 0L)))
				.toList();
		});
	}

	RoleDto.Role get(long id) {
		return readOnlyTx.execute(s -> {
			RoleRow role = repository.role(id).orElseThrow(Errors::notFound);
			return toDto(role, repository.permissionsOf(id), repository.roleUserCounts().getOrDefault(id, 0L));
		});
	}

	RoleDto.Role create(RoleDto.Request request) {
		Set<String> codes = knownCodes(request.permissions());
		long id = tx.execute(s -> {
			ManagerRights me = rights.current();
			requireNoEscalation(me, codes);
			if (repository.roleNameExists(request.name(), null)) {
				throw Errors.duplicateName(request.name());
			}
			long roleId = repository.insertRole(tenantId(), request.name(), me.userId());
			repository.replacePermissions(tenantId(), roleId, codes);
			audit.record("role", roleId, "ROLE_CREATE", null, values(request.name(), codes));
			return roleId;
		});
		return get(id);
	}

	RoleDto.Role update(long id, RoleDto.Request request) {
		Set<String> codes = knownCodes(request.permissions());
		List<Long> affected = tx.execute(s -> {
			ManagerRights me = rights.current();
			RoleRow role = customRole(id);
			if (!me.owner() && !me.manageableCompanies().containsAll(repository.companiesOfRole(id))) {
				throw UserErrors.roleUsedElsewhere();
			}
			Set<String> before = repository.permissionsOf(id);
			Set<String> added = new TreeSet<>(codes);
			added.removeAll(before);
			requireNoEscalation(me, added);
			if (repository.roleNameExists(request.name(), id)) {
				throw Errors.duplicateName(request.name());
			}
			repository.updateRoleName(id, request.name(), me.userId());
			repository.replacePermissions(tenantId(), id, codes);
			if (!role.name().equals(request.name()) || !before.equals(codes)) {
				audit.record("role", id, "ROLE_UPDATE", values(role.name(), before), values(request.name(), codes));
			}
			// the users of this role keep the old permissions in their session: end them (after the commit)
			return before.equals(codes) ? List.<Long>of() : repository.usersWithRole(id);
		});
		sessions.endAll(affected);
		return get(id);
	}

	RoleDto.Role archive(long id) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			RoleRow role = customRole(id);
			if (!role.active()) {
				return;
			}
			long users = repository.usersWithRole(id).size();
			if (users > 0) {
				throw UserErrors.roleInUse(users);
			}
			repository.setRoleActive(id, false, me.userId());
			audit.record("role", id, "ROLE_ARCHIVE", Map.of("active", true), Map.of("active", false));
		});
		return get(id);
	}

	RoleDto.Role unarchive(long id) {
		tx.executeWithoutResult(s -> {
			ManagerRights me = rights.current();
			RoleRow role = customRole(id);
			if (role.active()) {
				return;
			}
			requireNoEscalation(me, repository.permissionsOf(id));
			repository.setRoleActive(id, true, me.userId());
			audit.record("role", id, "ROLE_UNARCHIVE", Map.of("active", false), Map.of("active", true));
		});
		return get(id);
	}

	// ---------- rules ----------

	/** A custom role of the tenant, locked (404 if unknown / other tenant, 409 for a system role). */
	private RoleRow customRole(long id) {
		RoleRow role = repository.lockRole(id, true).orElseThrow(Errors::notFound);
		if (role.system()) {
			throw UserErrors.systemRoleReadOnly();
		}
		return role;
	}

	/** A non-owner may only put in a role the permissions they have in the CURRENT company. */
	private static void requireNoEscalation(ManagerRights me, Set<String> codes) {
		if (me.owner()) {
			return;
		}
		Set<String> missing = me.missingIn(CompanyScope.current().companyId(), codes);
		if (!missing.isEmpty()) {
			throw UserErrors.escalation(missing);
		}
	}

	private static Set<String> knownCodes(List<String> requested) {
		Set<String> codes = new TreeSet<>();
		for (String code : requested) {
			String trimmed = code.strip();
			if (Permission.fromCode(trimmed).isEmpty()) {
				throw Errors.validation("permissions", "permission inconnue : " + trimmed);
			}
			codes.add(trimmed);
		}
		return codes;
	}

	private static Map<String, Object> values(String name, Set<String> codes) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("name", name);
		values.put("permissions", List.copyOf(new TreeSet<>(codes)));
		return values;
	}

	private static RoleDto.Role toDto(RoleRow r, Set<String> permissions, long users) {
		return new RoleDto.Role(r.id(), r.name(), r.system(), r.systemCode(), r.active(),
				List.copyOf(new TreeSet<>(permissions)), users, r.updatedAt());
	}

	private static long tenantId() {
		return TenantContext.require().value();
	}

}
