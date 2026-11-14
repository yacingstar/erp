package dz.erp.backend.masterdata;

import java.util.Optional;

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

	public Optional<SupplierInfo> supplier(long id) {
		return jdbc.sql("""
				SELECT id, code, name, address, wilaya, rc, nif, nis, ai, payment_terms_days, active
				  FROM supplier WHERE company_id = ? AND id = ?""")
			.params(CompanyScope.current().companyId(), id)
			.query((rs, i) -> new SupplierInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
					rs.getString("address"), rs.getString("wilaya"), rs.getString("rc"), rs.getString("nif"),
					rs.getString("nis"), rs.getString("ai"), rs.getInt("payment_terms_days"), rs.getBoolean("active")))
			.optional();
	}

	/** The supplier, if it is this company's AND active; otherwise 400 INVALID_REFERENCE on {@code field}. */
	public SupplierInfo requireActiveSupplier(long id, String field) {
		return supplier(id).filter(SupplierInfo::active).orElseThrow(() -> Errors.invalidReference(field, id));
	}

}
