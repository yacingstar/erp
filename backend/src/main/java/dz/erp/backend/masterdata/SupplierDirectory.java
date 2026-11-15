package dz.erp.backend.masterdata;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What other modules (purchases) may read about suppliers: public API of the master-data module. Always the
 * CURRENT company.
 */
@Service
@Transactional(readOnly = true)
public class SupplierDirectory {

	/** The supplier fields a purchase document copies at validation (its "snapshot"). */
	public record SupplierInfo(long id, String code, String name, String address, String wilaya, String rc,
			String nif, String nis, String ai, int paymentTermsDays, boolean active) {
	}

	private final JdbcClient jdbc;

	SupplierDirectory(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private static final String SELECT = """
			SELECT id, code, name, address, wilaya, rc, nif, nis, ai, payment_terms_days, active FROM supplier""";

	public Optional<SupplierInfo> supplier(long id) {
		return jdbc.sql(SELECT + " WHERE company_id = ? AND id = ?")
			.params(CompanyScope.current().companyId(), id)
			.query(SupplierDirectory::info)
			.optional();
	}

	/** The suppliers of the current company among {@code ids} (archived included), by id. */
	public Map<Long, SupplierInfo> suppliers(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql(SELECT + " WHERE company_id = :company AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(SupplierDirectory::info)
			.list()
			.stream()
			.collect(Collectors.toMap(SupplierInfo::id, Function.identity()));
	}

	private static SupplierInfo info(ResultSet rs, int row) throws SQLException {
		return new SupplierInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
				rs.getString("address"), rs.getString("wilaya"), rs.getString("rc"), rs.getString("nif"),
				rs.getString("nis"), rs.getString("ai"), rs.getInt("payment_terms_days"), rs.getBoolean("active"));
	}

	/** The supplier, if it is this company's AND active; otherwise 400 INVALID_REFERENCE on {@code field}. */
	public SupplierInfo requireActiveSupplier(long id, String field) {
		return supplier(id).filter(SupplierInfo::active).orElseThrow(() -> Errors.invalidReference(field, id));
	}

}
