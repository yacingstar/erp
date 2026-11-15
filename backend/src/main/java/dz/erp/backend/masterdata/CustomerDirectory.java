package dz.erp.backend.masterdata;

import java.math.BigDecimal;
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
 * What other modules (sales) may read about customers: public API of the master-data module. Always the CURRENT
 * company; a customer of another company is simply absent.
 */
@Service
@Transactional(readOnly = true)
public class CustomerDirectory {

	/** Code of the counter-sale customer created for every company by the onboarding CLI. */
	public static final String COUNTER_CUSTOMER_CODE = "COMPTOIR";

	/**
	 * The customer fields a sales document needs: its snapshot (name, address, fiscal ids, tax regime, TVA
	 * exemption), its price level, its credit limit (null = no limit) and its payment terms.
	 */
	public record CustomerInfo(long id, String code, String name, String address, String wilaya, String rc,
			String nif, String nis, String ai, String taxRegime, boolean tvaExempt, long priceLevelId,
			BigDecimal creditLimit, int paymentTermsDays, boolean active) {

		/** The "Client comptoir" customer: never limited by a credit limit. */
		public boolean isCounterCustomer() {
			return COUNTER_CUSTOMER_CODE.equals(code);
		}

		public boolean isIfu() {
			return "IFU".equals(taxRegime);
		}

	}

	private static final String SELECT = """
			SELECT id, code, name, address, wilaya, rc, nif, nis, ai, tax_regime, tva_exempt, price_level_id,
			       credit_limit, payment_terms_days, active
			  FROM customer""";

	private final JdbcClient jdbc;

	CustomerDirectory(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<CustomerInfo> customer(long id) {
		return jdbc.sql(SELECT + " WHERE company_id = ? AND id = ?")
			.params(CompanyScope.current().companyId(), id)
			.query(CustomerDirectory::info)
			.optional();
	}

	/** The customers of the current company among {@code ids} (archived included), by id. */
	public Map<Long, CustomerInfo> customers(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql(SELECT + " WHERE company_id = :company AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query(CustomerDirectory::info)
			.list()
			.stream()
			.collect(Collectors.toMap(CustomerInfo::id, Function.identity()));
	}

	private static CustomerInfo info(ResultSet rs, int row) throws SQLException {
		return new CustomerInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
				rs.getString("address"), rs.getString("wilaya"), rs.getString("rc"), rs.getString("nif"),
				rs.getString("nis"), rs.getString("ai"), rs.getString("tax_regime"), rs.getBoolean("tva_exempt"),
				rs.getLong("price_level_id"), rs.getBigDecimal("credit_limit"), rs.getInt("payment_terms_days"),
				rs.getBoolean("active"));
	}

	/** The customer, if it is this company's AND active; otherwise 400 INVALID_REFERENCE on {@code field}. */
	public CustomerInfo requireActiveCustomer(long id, String field) {
		return customer(id).filter(CustomerInfo::active).orElseThrow(() -> Errors.invalidReference(field, id));
	}

	/** The name of a price level of the current company (Gros, Demi-gros...), if it exists. */
	public Optional<String> priceLevelName(long priceLevelId) {
		return jdbc.sql("SELECT name FROM price_level WHERE company_id = ? AND id = ?")
			.params(CompanyScope.current().companyId(), priceLevelId)
			.query(String.class)
			.optional();
	}

	/** The company's counter-sale customer (code COMPTOIR); it can't be archived nor renamed (report 13). */
	public CustomerInfo counterCustomer() {
		long id = jdbc.sql("SELECT id FROM customer WHERE company_id = ? AND code = ?")
			.params(CompanyScope.current().companyId(), COUNTER_CUSTOMER_CODE)
			.query(Long.class)
			.optional()
			.orElseThrow(() -> new IllegalStateException("the company has no " + COUNTER_CUSTOMER_CODE + " customer"));
		return customer(id).orElseThrow();
	}

}
