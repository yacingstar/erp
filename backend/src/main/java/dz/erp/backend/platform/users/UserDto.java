package dz.erp.backend.platform.users;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/settings/users. Passwords appear ONLY in {@link Created} and {@link PasswordReset}, once. */
public final class UserDto {

	private UserDto() {
	}

	/**
	 * Create / edit (PUT = the whole object). Phone and / or e-mail (at least one: it is the login); the phone is
	 * stored in its +213... form. {@code owner} left out = false; only an owner may set it.
	 */
	public record Request(@NotBlank @Size(max = FieldLimits.NAME) String fullName,
			@Size(max = FieldLimits.CODE) String phone, @Email @Size(max = FieldLimits.TEXT) String email,
			@NotNull @Pattern(regexp = "fr|ar|en") String language, Boolean owner) {

		public Request {
			fullName = Inputs.clean(fullName);
			phone = Inputs.clean(phone);
			email = Inputs.clean(email);
		}

	}

	/** {@code depotId} null = all the depots of the company. */
	public record AccessRequest(@NotNull @Positive Long companyId, @Positive Long depotId,
			@NotNull @Positive Long roleId) {
	}

	/** One access row: company + depot (null = "tous les dépôts") + role. */
	public record Access(long id, long companyId, String companyName, Long depotId, String depotCode,
			String depotName, long roleId, String roleName) {
	}

	/**
	 * @param locked      too many wrong passwords: login refused until {@code lockedUntil} (unlock clears it)
	 * @param manageable  the current manager may edit this user (identity, password, active)
	 * @param accesses    only the accesses in the companies the current manager may manage (all for an owner)
	 */
	public record ListItem(long id, String fullName, String phone, String email, String language, boolean owner,
			boolean active, boolean locked, boolean mustChangePassword, Instant lastLoginAt, boolean manageable,
			List<Access> accesses) {
	}

	/** @param self this is the logged-in manager */
	public record Detail(long id, String fullName, String phone, String email, String language, boolean owner,
			boolean active, boolean locked, Instant lockedUntil, boolean mustChangePassword, Instant lastLoginAt,
			Instant createdAt, Instant updatedAt, boolean manageable, boolean self, List<Access> accesses) {
	}

	/** Answer of the creation: the temporary password, shown ONCE (only its bcrypt hash is stored). */
	public record Created(Detail user, String temporaryPassword) {
	}

	/** Answer of a password reset: the new temporary password, shown ONCE. */
	public record PasswordReset(String temporaryPassword) {
	}

	/** What the "Accès" tab may offer: the companies the manager may manage (+ their active depots), active roles. */
	public record Options(List<CompanyOption> companies, List<RoleOption> roles) {
	}

	public record CompanyOption(long id, String name, List<DepotOption> depots) {
	}

	public record DepotOption(long id, String code, String name) {
	}

	public record RoleOption(long id, String name, boolean system, List<String> permissions) {
	}

}
