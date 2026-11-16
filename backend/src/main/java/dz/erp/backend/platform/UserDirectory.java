package dz.erp.backend.platform;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The names of the users of the CURRENT tenant (public API of the platform module), e.g. "created by" / "validated by"
 * in the sales report. Row-Level Security keeps another tenant's users absent.
 */
@Service
@Transactional(readOnly = true)
public class UserDirectory {

	private final JdbcClient jdbc;

	UserDirectory(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** user id → full name, for the users among {@code ids} (inactive ones included). */
	public Map<Long, String> names(Collection<Long> ids) {
		Map<Long, String> names = new HashMap<>();
		if (ids.isEmpty()) {
			return names;
		}
		jdbc.sql("SELECT id, full_name FROM app_user WHERE id IN (:ids)")
			.param("ids", List.copyOf(ids))
			.query(rs -> {
				names.put(rs.getLong("id"), rs.getString("full_name"));
			});
		return names;
	}

}
