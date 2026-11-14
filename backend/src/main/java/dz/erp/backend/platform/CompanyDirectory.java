package dz.erp.backend.platform;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What other modules may read about the CURRENT company and its depots (public API of the platform module), so
 * they never query the company / depot tables themselves. The company is always the logged-in user's one
 * ({@link CompanyScope}).
 */
@Service
@Transactional(readOnly = true)
public class CompanyDirectory {

	/** A depot of the current company. */
	public record DepotInfo(long id, String code, String name, boolean active) {
	}

	private final JdbcClient jdbc;

	CompanyDirectory(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** NORMAL or IFU: copied onto documents at validation (purchase cost, sales TVA). */
	public String currentTaxRegime() {
		return jdbc.sql("SELECT tax_regime FROM company WHERE id = ?")
			.param(CompanyScope.current().companyId())
			.query(String.class)
			.single();
	}

	/**
	 * The highest discount % (line or global) a user without sales.price_override may give on a sales document
	 * (company.max_discount_pct, 0 = no discount without that permission).
	 */
	public BigDecimal currentMaxDiscountPct() {
		return jdbc.sql("SELECT max_discount_pct FROM company WHERE id = ?")
			.param(CompanyScope.current().companyId())
			.query(BigDecimal.class)
			.single();
	}

	/**
	 * The depot, if it belongs to the current company AND is active; otherwise 400 INVALID_REFERENCE on
	 * {@code field} (unknown, other company, archived: the caller can't tell which, on purpose).
	 */
	public DepotInfo requireActiveDepot(long depotId, String field) {
		DepotInfo depot = depots(List.of(depotId)).get(depotId);
		if (depot == null || !depot.active()) {
			throw Errors.invalidReference(field, depotId);
		}
		return depot;
	}

	/** The depots of the current company among {@code ids} (archived ones included), by id. */
	public Map<Long, DepotInfo> depots(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("SELECT id, code, name, active FROM depot WHERE company_id = :company AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query((rs, i) -> new DepotInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
					rs.getBoolean("active")))
			.list()
			.stream()
			.collect(Collectors.toMap(DepotInfo::id, Function.identity()));
	}

	/** All depots of the current company (archived included), by code. */
	public List<DepotInfo> allDepots() {
		return jdbc.sql("SELECT id, code, name, active FROM depot WHERE company_id = ? ORDER BY code, id")
			.param(CompanyScope.current().companyId())
			.query((rs, i) -> new DepotInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
					rs.getBoolean("active")))
			.list();
	}

}
