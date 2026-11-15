package dz.erp.backend.platform.users;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.users.UserRepository.AccessRow;
import dz.erp.backend.platform.users.UserRepository.UserRow;

/**
 * What the logged-in manager may do in user management, read from the database at each request (not from the
 * session, which may be older):
 * <ul>
 *   <li>an OWNER manages every active company of the tenant and has every permission;</li>
 *   <li>anyone else manages only the companies where one of their roles has {@code platform.users.manage}, and has
 *       in each company the union of their roles' permissions there.</li>
 * </ul>
 * Rules built on it (UserService / RoleService):
 * <ul>
 *   <li>visible users: owner = all; others = users with an access in a company they manage, or without any access
 *       (just created);</li>
 *   <li>a user's identity / password / active flag may be changed only if ALL that user's accesses are in companies
 *       the manager manages (and an owner only by an owner);</li>
 *   <li>no privilege escalation: a non-owner can only give (role to a user in company C, permission added to a role)
 *       permissions they have themselves (in C / in the current company).</li>
 * </ul>
 */
record ManagerRights(long userId, boolean owner, Set<Long> manageableCompanies,
		Map<Long, Set<String>> permissionsByCompany) {

	static final Set<String> ALL_PERMISSIONS = Arrays.stream(Permission.values())
		.map(Permission::code)
		.collect(Collectors.toUnmodifiableSet());

	static ManagerRights of(UserRow manager, List<Long> activeCompanyIds, Map<Long, Set<String>> permissionsByCompany) {
		if (manager.owner()) {
			return new ManagerRights(manager.id(), true, Set.copyOf(activeCompanyIds), Map.of());
		}
		Set<Long> manageable = permissionsByCompany.entrySet().stream()
			.filter(e -> e.getValue().contains(Permission.USERS_MANAGE.code()))
			.map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
		return new ManagerRights(manager.id(), false, manageable, Map.copyOf(permissionsByCompany));
	}

	boolean canManageCompany(long companyId) {
		return manageableCompanies.contains(companyId);
	}

	/** The manager's permissions in a company (known codes only). */
	Set<String> permissionsIn(long companyId) {
		if (owner) {
			return ALL_PERMISSIONS;
		}
		return permissionsByCompany.getOrDefault(companyId, Set.of()).stream()
			.filter(ALL_PERMISSIONS::contains)
			.collect(Collectors.toUnmodifiableSet());
	}

	/** The codes of {@code wanted} the manager does NOT have in that company (empty = no escalation). */
	Set<String> missingIn(long companyId, Set<String> wanted) {
		Set<String> mine = permissionsIn(companyId);
		return wanted.stream().filter(code -> !mine.contains(code)).collect(Collectors.toCollection(TreeSet::new));
	}

	boolean canSee(List<AccessRow> accessesOfUser) {
		return owner || accessesOfUser.isEmpty() || accessesOfUser.stream().anyMatch(a -> canManageCompany(a.companyId()));
	}

	/** May change the identity, password and active flag (the caller checks "an owner only by an owner" first). */
	boolean canManageUser(UserRow user, List<AccessRow> accessesOfUser) {
		return owner || (!user.owner() && accessesOfUser.stream().allMatch(a -> canManageCompany(a.companyId())));
	}

	/** The accesses this manager may see / change: all for an owner, else those of the companies they manage. */
	List<AccessRow> visibleAccesses(List<AccessRow> accessesOfUser) {
		return owner ? accessesOfUser : accessesOfUser.stream().filter(a -> canManageCompany(a.companyId())).toList();
	}

}
