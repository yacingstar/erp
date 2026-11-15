package dz.erp.backend.platform.users;

import java.util.Map;
import java.util.Set;

import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;

/** The refusals of user / role management (codes translated by the SPA: errors.<code>). */
final class UserErrors {

	private UserErrors() {
	}

	/** 403: only an owner may create / change / deactivate an owner, or give / take is_owner. */
	static ApiException ownerOnly() {
		return new ApiException(HttpStatus.FORBIDDEN, "OWNER_ONLY",
				"Seul un propriétaire peut modifier un propriétaire ou donner ce statut.");
	}

	/** 409: the last active owner can't be deactivated or lose is_owner. */
	static ApiException lastOwner() {
		return Errors.conflict("LAST_OWNER", "Il doit toujours rester au moins un propriétaire actif.");
	}

	static ApiException selfDeactivation() {
		return Errors.conflict("SELF_DEACTIVATION", "Vous ne pouvez pas désactiver votre propre compte.");
	}

	static ApiException selfPasswordReset() {
		return Errors.conflict("SELF_PASSWORD_RESET",
				"Pour votre propre compte, utilisez « Changer le mot de passe ».");
	}

	static ApiException lastOwnAccess() {
		return Errors.conflict("LAST_OWN_ACCESS", "Vous ne pouvez pas retirer votre dernier accès.");
	}

	/** 403: a non-owner tried to give permissions they don't have ({@code permissions} = the missing codes). */
	static ApiException escalation(Set<String> missing) {
		return new ApiException(HttpStatus.FORBIDDEN, "PERMISSION_ESCALATION",
				"Vous ne pouvez pas donner des permissions que vous n'avez pas vous-même.",
				Map.of("permissions", missing.stream().sorted().toList()));
	}

	static ApiException companyNotManageable(long companyId) {
		return new ApiException(HttpStatus.FORBIDDEN, "COMPANY_NOT_MANAGEABLE",
				"Vous ne gérez pas les utilisateurs de cette société.", Map.of("companyId", companyId));
	}

	static ApiException userNotManageable() {
		return new ApiException(HttpStatus.FORBIDDEN, "USER_NOT_MANAGEABLE",
				"Cet utilisateur a aussi des accès dans une société que vous ne gérez pas.");
	}

	static ApiException loginTaken(String field) {
		return Errors.conflict("LOGIN_TAKEN", "Ce téléphone ou cet e-mail est déjà utilisé par un autre compte.",
				Map.of("field", field));
	}

	static ApiException accessExists() {
		return Errors.conflict("ACCESS_EXISTS", "Cet utilisateur a déjà un accès à ce dépôt (ou à tous les dépôts).");
	}

	static ApiException systemRoleReadOnly() {
		return Errors.conflict("SYSTEM_ROLE_READ_ONLY",
				"Un rôle prédéfini ne peut pas être modifié : dupliquez-le pour créer un rôle personnalisé.");
	}

	static ApiException roleInUse(long users) {
		return Errors.conflict("ROLE_IN_USE", "Ce rôle est encore donné à des utilisateurs.", Map.of("users", users));
	}

	static ApiException roleUsedElsewhere() {
		return new ApiException(HttpStatus.FORBIDDEN, "ROLE_USED_ELSEWHERE",
				"Ce rôle est utilisé dans une société que vous ne gérez pas.");
	}

}
