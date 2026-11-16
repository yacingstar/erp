package dz.erp.backend.shared.security;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The SQL side of {@link DepotAccess} for reports: the condition that keeps only the rows of the depots the current
 * user may use (documents are depot-bound, BLUEPRINT Group 5 "Depot access").
 * <ul>
 *   <li>{@code depotId} given (a filter of the report): it must be a depot of the user (403 DEPOT_NOT_ACCESSIBLE);</li>
 *   <li>otherwise: the owner sees every depot (no condition); another user only their depots (none = no row).</li>
 * </ul>
 */
public final class DepotScope {

	private DepotScope() {
	}

	/**
	 * @param column  the depot column, e.g. {@code "d.depot_id"}
	 * @param depotId the depot filter of the request, or null
	 * @param params  the query parameters: {@code depot} or {@code depots} is added when needed
	 * @return the condition to append to a WHERE clause, starting with " AND", or ""
	 */
	public static String condition(String column, Long depotId, Map<String, Object> params) {
		if (depotId != null) {
			DepotAccess.requireUsable(depotId, "depotId");
			params.put("depot", depotId);
			return " AND " + column + " = :depot";
		}
		Optional<Set<Long>> restriction = DepotAccess.restriction();
		if (restriction.isEmpty()) {
			return "";
		}
		if (restriction.get().isEmpty()) {
			return " AND FALSE";
		}
		params.put("depots", List.copyOf(restriction.get()));
		return " AND " + column + " IN (:depots)";
	}

}
