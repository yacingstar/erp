package dz.erp.backend.platform.users;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/settings/roles. */
public final class RoleDto {

	private RoleDto() {
	}

	/** A custom role: its name and its permission codes (the catalogue: GET /api/settings/roles/permissions). */
	public record Request(@NotBlank @Size(max = FieldLimits.NAME) String name,
			@NotNull @Size(max = 200) List<@NotBlank String> permissions) {

		public Request {
			name = Inputs.clean(name);
		}

	}

	/**
	 * @param system     a ready-made role (Propriétaire, Gérant, Caissier...): read-only, can be copied
	 * @param systemCode OWNER, MANAGER, CASHIER, STOREKEEPER, SALES; null for a custom role
	 * @param userCount  users who have it in at least one access
	 */
	public record Role(long id, String name, boolean system, String systemCode, boolean active,
			List<String> permissions, long userCount, Instant updatedAt) {
	}

	/** The permission catalogue (platform.Permission), grouped like the role editor shows it. */
	public record PermissionGroupDto(String group, List<PermissionDto> permissions) {
	}

	public record PermissionDto(String code, String descriptionFr, String descriptionAr) {
	}

}
