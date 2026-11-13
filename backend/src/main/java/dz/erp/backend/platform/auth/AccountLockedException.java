package dz.erp.backend.platform.auth;

import java.time.Instant;
import java.util.Map;

import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;

/**
 * 423 ACCOUNT_LOCKED (+ {@code lockedUntil}): too many wrong passwords. Its own type so that the change-password
 * endpoint can recognise it and also end the current session before answering.
 */
class AccountLockedException extends ApiException {

	AccountLockedException(Instant lockedUntil) {
		super(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
				"Compte bloqué après trop de mots de passe incorrects. Réessayez plus tard.",
				Map.of("lockedUntil", lockedUntil.toString()));
	}

}
