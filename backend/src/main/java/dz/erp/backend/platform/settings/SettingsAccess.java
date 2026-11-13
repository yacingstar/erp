package dz.erp.backend.platform.settings;

/** {@code @PreAuthorize} expression of the settings endpoints (company info, depots). */
final class SettingsAccess {

	static final String EDIT = "hasAuthority('platform.settings.edit')";

	private SettingsAccess() {
	}

}
