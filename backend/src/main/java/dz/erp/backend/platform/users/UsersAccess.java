package dz.erp.backend.platform.users;

/** {@code @PreAuthorize} expression of user and role management (permission of the CURRENT company). */
final class UsersAccess {

	static final String MANAGE = "hasAuthority('platform.users.manage')";

	private UsersAccess() {
	}

}
