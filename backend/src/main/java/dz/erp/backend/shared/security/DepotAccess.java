package dz.erp.backend.shared.security;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;

/**
 * "May the logged-in user work with this depot?" — the ONE check every document module uses (purchases, stock
 * transfers and counts, later sales and payments).
 * <p>
 * A user's depots come from {@code user_access} ({@link CurrentUser#depotIds()}: all depots of the company when one
 * access row has depot_id NULL, else the listed ones). The tenant owner may use every depot.
 * <ul>
 *   <li>READING an existing document of a depot the user can't use: 404 {@code NOT_FOUND}, as if it did not exist
 *       ({@link #requireReadable}); lists simply leave those documents out ({@link #restriction()});</li>
 *   <li>USING a depot in a new or changed document (the depot id in the request body): 403
 *       {@code DEPOT_NOT_ACCESSIBLE}, details {@code {field, depotId}} ({@link #requireUsable}).</li>
 * </ul>
 * A document with two depots (a transfer) needs BOTH. This only checks the user's rights; that the depot exists,
 * belongs to the company and is active is checked by {@code CompanyDirectory.requireActiveDepot}.
 */
public final class DepotAccess {

	private DepotAccess() {
	}

	/**
	 * The depots the current user is limited to, or empty = no limit (owner). Use it to filter lists:
	 * {@code restriction().ifPresent(ids -> spec.and(root.get("depotId").in(ids)))}. An empty set (a user without any
	 * depot) means "nothing".
	 */
	public static Optional<Set<Long>> restriction() {
		CurrentUser user = CurrentUserContext.require();
		return user.isOwner() ? Optional.empty() : Optional.of(user.depotIds());
	}

	/** True if the current user may work with this depot. */
	public static boolean canUse(long depotId) {
		CurrentUser user = CurrentUserContext.require();
		return user.isOwner() || user.canUseDepot(depotId);
	}

	/** True if the current user may work with ALL these depots. */
	public static boolean canUseAll(Collection<Long> depotIds) {
		return depotIds.stream().allMatch(DepotAccess::canUse);
	}

	/** Reading a document of these depots: 404 NOT_FOUND unless the user may use all of them. */
	public static void requireReadable(long... depotIds) {
		for (long depotId : depotIds) {
			if (!canUse(depotId)) {
				throw Errors.notFound();
			}
		}
	}

	/** A depot typed in a new / changed document ({@code field} = its request field): 403 DEPOT_NOT_ACCESSIBLE. */
	public static void requireUsable(long depotId, String field) {
		if (!canUse(depotId)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "DEPOT_NOT_ACCESSIBLE",
					"Vous n'avez pas accès à ce dépôt.", Map.of("field", field, "depotId", depotId));
		}
	}

}
