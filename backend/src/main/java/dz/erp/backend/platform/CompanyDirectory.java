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
	 * What a printed document shows about OUR company (header, bank, regime) + its print settings.
	 *
	 * @param taxRegime        the CURRENT regime (a validated document prints its own snapshot instead)
	 * @param documentLanguage default print language: FR, AR, BILINGUAL
	 * @param logo             PNG / JPEG bytes, or null; {@code logoContentType} = image/png or image/jpeg
	 */
	public record PrintHeader(String legalName, String tradeName, String legalForm, String address, String wilaya,
			String commune, String phone, String email, String rc, String nif, String nis, String ai, String rib,
			String bankName, String taxRegime, String documentLanguage, byte[] logo, String logoContentType,
			BigDecimal capitalSocial) {
	}

	/** The current company's header for printed documents (with the logo bytes). */
	public PrintHeader currentPrintHeader() {
		return jdbc.sql("""
				SELECT legal_name, trade_name, legal_form, address, wilaya, commune, phone, email::text AS email, rc,
				       nif, nis, ai, rib, bank_name, tax_regime, document_language, logo, logo_content_type,
				       capital_social
				  FROM company WHERE id = ?""")
			.param(CompanyScope.current().companyId())
			.query((rs, i) -> new PrintHeader(rs.getString("legal_name"), rs.getString("trade_name"),
					rs.getString("legal_form"), rs.getString("address"), rs.getString("wilaya"), rs.getString("commune"),
					rs.getString("phone"), rs.getString("email"), rs.getString("rc"), rs.getString("nif"),
					rs.getString("nis"), rs.getString("ai"), rs.getString("rib"), rs.getString("bank_name"),
					rs.getString("tax_regime"), rs.getString("document_language"), rs.getBytes("logo"),
					rs.getString("logo_content_type"), rs.getBigDecimal("capital_social")))
			.single();
	}

	/** The default language of the current company's printed documents: FR, AR or BILINGUAL. */
	public String currentDocumentLanguage() {
		return jdbc.sql("SELECT document_language FROM company WHERE id = ?")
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
