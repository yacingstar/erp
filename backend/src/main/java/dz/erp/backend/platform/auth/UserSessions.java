package dz.erp.backend.platform.auth;

import java.util.Collection;

import dz.erp.backend.shared.security.CurrentUser;

import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;

/**
 * Ends the HTTP sessions of a user (all their browsers / devices). Spring Session stores the principal name
 * (= the user id, see {@link CurrentUser#getName()}) in spring_session.principal_name, so they are found by it.
 * <p>
 * Used when what a session holds is no longer true: password changed or reset, user deactivated, accesses / roles /
 * permissions changed (permissions and depots are computed at login and kept in the session). The user's next
 * request is then anonymous (401): they log in again and get their NEW rights.
 * <p>
 * Call it AFTER the change is committed: a login made in between would otherwise still read the old rights.
 * (Spring Session deletes in its own transaction, REQUIRES_NEW, and spring_session has no RLS.)
 */
@Component
public class UserSessions {

	private final FindByIndexNameSessionRepository<? extends Session> sessions;

	UserSessions(FindByIndexNameSessionRepository<? extends Session> sessions) {
		this.sessions = sessions;
	}

	/** Ends every session of this user. */
	public void endAll(long userId) {
		endAllExcept(userId, null);
	}

	/** Ends every session of these users. */
	public void endAll(Collection<Long> userIds) {
		userIds.forEach(this::endAll);
	}

	/** Ends every session of the user except {@code keepSessionId} ({@code null} = end them all). */
	void endAllExcept(long userId, String keepSessionId) {
		sessions.findByPrincipalName(Long.toString(userId)).keySet().stream()
			.filter(id -> !id.equals(keepSessionId))
			.forEach(sessions::deleteById);
	}

}
