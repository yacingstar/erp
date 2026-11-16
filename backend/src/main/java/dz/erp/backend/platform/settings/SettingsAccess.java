package dz.erp.backend.platform.settings;

/** {@code @PreAuthorize} expressions of the settings endpoints (company info, depots). */
final class SettingsAccess {

	static final String EDIT = "hasAuthority('platform.settings.edit')";

	/**
	 * Reading company info, depots (and the stamp duty brackets, in sales): platform.settings.view (a Gérant: the
	 * screens are read-only) or platform.settings.edit.
	 */
	static final String VIEW = "hasAuthority('platform.settings.view') or hasAuthority('platform.settings.edit')";

	private SettingsAccess() {
	}

}
