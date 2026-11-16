package dz.erp.backend.masterdata;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import dz.erp.backend.masterdata.product.PriceGridService;
import dz.erp.backend.masterdata.reference.ProductFamilyService;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What other modules (stock, purchases, later sales) may read about products and packagings: public API of the
 * master-data module, so they never query the product tables themselves. Always the CURRENT company
 * ({@link CompanyScope}); a product of another company is simply absent.
 * <p>
 * {@link ProductInfo#costPrice()} is the CMUP. The stock module needs it for its moves; showing it to a user is the
 * caller's decision (masterdata.cost.view).
 */
@Service
@Transactional(readOnly = true)
public class ProductCatalog {

	/**
	 * @param taxRatePct  the current rate of the product's TVA (snapshot onto document lines)
	 * @param costPrice   CMUP per base unit
	 */
	public record ProductInfo(long id, String code, String nameFr, String nameAr, Long familyId, long baseUnitId,
			String baseUnitCode, long taxRateId, BigDecimal taxRatePct, BigDecimal minStock, boolean trackLots,
			boolean trackExpiry, boolean active, BigDecimal costPrice) {

		/** A lot is required for this product's stock (a lot carries the expiry date, so expiry tracking needs one too). */
		public boolean needsLot() {
			return trackLots || trackExpiry;
		}

	}

	/** @param qtyPerPackage base units in one package (> 0) */
	public record PackagingInfo(long id, long productId, String name, BigDecimal qtyPerPackage, boolean active) {
	}

	/** The few columns a stock list needs to filter and sort products: id, code, minimum stock, active. */
	public record StockKey(long id, String code, BigDecimal minStock, boolean active) {
	}

	private static final String PRODUCT_SELECT = """
			SELECT p.id, p.code, p.name_fr, p.name_ar, p.family_id, p.base_unit_id, u.code AS unit_code,
			       p.tax_rate_id, t.rate AS tax_rate, p.min_stock, p.track_lots, p.track_expiry, p.active, p.cost_price
			  FROM product p
			  JOIN unit u ON u.company_id = p.company_id AND u.id = p.base_unit_id
			  JOIN tax_rate t ON t.company_id = p.company_id AND t.id = p.tax_rate_id
			""";

	private final JdbcClient jdbc;

	private final ProductFamilyService families;

	ProductCatalog(JdbcClient jdbc, ProductFamilyService families) {
		this.jdbc = jdbc;
		this.families = families;
	}

	public Optional<ProductInfo> product(long id) {
		return Optional.ofNullable(products(List.of(id)).get(id));
	}

	/** The products of the current company among {@code ids} (archived ones included), by id. */
	public Map<Long, ProductInfo> products(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<Long, ProductInfo> result = new LinkedHashMap<>();
		jdbc.sql(PRODUCT_SELECT + " WHERE p.company_id = :company AND p.id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(Set.copyOf(ids)))
			.query(ProductCatalog::product)
			.list()
			.forEach(p -> result.put(p.id(), p));
		return result;
	}

	/** The product, if it is this company's AND active; otherwise 400 INVALID_REFERENCE on {@code field}. */
	public ProductInfo requireActiveProduct(long id, String field) {
		return product(id).filter(ProductInfo::active).orElseThrow(() -> Errors.invalidReference(field, id));
	}

	/** A packaging of THIS product (another product's packaging is absent). */
	public Optional<PackagingInfo> packaging(long productId, long packagingId) {
		return jdbc.sql("""
				SELECT id, product_id, name, qty_per_package, active FROM product_packaging
				 WHERE company_id = ? AND id = ? AND product_id = ?""")
			.params(CompanyScope.current().companyId(), packagingId, productId)
			.query((rs, i) -> new PackagingInfo(rs.getLong("id"), rs.getLong("product_id"), rs.getString("name"),
					rs.getBigDecimal("qty_per_package"), rs.getBoolean("active")))
			.optional();
	}

	/** The packaging, if it belongs to the product AND is active; otherwise 400 INVALID_REFERENCE on {@code field}. */
	public PackagingInfo requireActivePackaging(long productId, long packagingId, String field) {
		return packaging(productId, packagingId).filter(PackagingInfo::active)
			.orElseThrow(() -> Errors.invalidReference(field, packagingId));
	}

	/**
	 * The sales price HT of a product for a price level, with the rules of the product lookup (report 13):
	 * per packaging: the packaging's own price, else base price x qty per package (4 decimals); per base unit
	 * ({@code packagingId} null): the base price. Empty when there is no price.
	 */
	public Optional<BigDecimal> levelPrice(long productId, Long packagingId, long priceLevelId) {
		long companyId = CompanyScope.current().companyId();
		Map<Long, BigDecimal> byPackaging = new java.util.HashMap<>();
		BigDecimal[] base = new BigDecimal[1];
		jdbc.sql("""
				SELECT packaging_id, price_ht FROM product_price
				 WHERE company_id = ? AND product_id = ? AND price_level_id = ?""")
			.params(companyId, productId, priceLevelId)
			.query(rs -> {
				Long packaging = rs.getObject("packaging_id", Long.class);
				if (packaging == null) {
					base[0] = rs.getBigDecimal("price_ht");
				}
				else {
					byPackaging.put(packaging, rs.getBigDecimal("price_ht"));
				}
			});
		if (packagingId == null) {
			return Optional.ofNullable(base[0]);
		}
		if (byPackaging.containsKey(packagingId)) {
			return Optional.of(byPackaging.get(packagingId));
		}
		if (base[0] == null) {
			return Optional.empty();
		}
		BigDecimal baseOne = base[0];
		return packaging(productId, packagingId)
			.map(p -> PriceGridService.baseTimesQty(baseOne, p.qtyPerPackage()));
	}

	/**
	 * Products of the current company (archived included) for a stock list, sorted by code.
	 *
	 * @param q        null, or the same search as the product list: code, FR / AR name, barcode, packaging barcode
	 * @param familyId null, or a family (its sub-families included)
	 */
	public List<StockKey> stockKeys(String q, Long familyId) {
		StringBuilder sql = new StringBuilder("SELECT p.id, p.code, p.min_stock, p.active FROM product p WHERE p.company_id = :company");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("company", CompanyScope.current().companyId());
		if (familyId != null) {
			Set<Long> familyIds = families.withDescendants(familyId);
			sql.append(" AND p.family_id IN (:families)");
			params.put("families", new ArrayList<>(familyIds));
		}
		if (q != null) {
			sql.append(" ").append("""
					AND (lower(p.code) LIKE :q ESCAPE '\\' OR lower(p.name_fr) LIKE :q ESCAPE '\\'
					      OR lower(p.name_ar) LIKE :q ESCAPE '\\' OR lower(p.barcode) LIKE :q ESCAPE '\\'
					      OR EXISTS (SELECT 1 FROM product_packaging k
					                  WHERE k.company_id = p.company_id AND k.product_id = p.id
					                    AND lower(k.barcode) LIKE :q ESCAPE '\\'))""");
			params.put("q", Specs.likePattern(q));
		}
		sql.append(" ORDER BY p.code, p.id");
		return jdbc.sql(sql.toString())
			.params(params)
			.query((rs, i) -> new StockKey(rs.getLong("id"), rs.getString("code"), rs.getBigDecimal("min_stock"),
					rs.getBoolean("active")))
			.list();
	}

	/** The ids of the products of a family of the current company, its sub-families included (reports filter). */
	public List<Long> productIdsOfFamily(long familyId) {
		return stockKeys(null, familyId).stream().map(StockKey::id).toList();
	}

	/** family id → name, for the families of the current company among {@code ids} (archived included). */
	public Map<Long, String> familyNames(Collection<Long> ids) {
		Map<Long, String> names = new LinkedHashMap<>();
		if (ids.isEmpty()) {
			return names;
		}
		jdbc.sql("SELECT id, name FROM product_family WHERE company_id = :company AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(Set.copyOf(ids)))
			.query(rs -> {
				names.put(rs.getLong("id"), rs.getString("name"));
			});
		return names;
	}

	private static ProductInfo product(ResultSet rs, int row) throws SQLException {
		Long familyId = rs.getObject("family_id", Long.class);
		return new ProductInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name_fr"), rs.getString("name_ar"),
				familyId, rs.getLong("base_unit_id"), rs.getString("unit_code"),
				rs.getLong("tax_rate_id"), rs.getBigDecimal("tax_rate"), rs.getBigDecimal("min_stock"),
				rs.getBoolean("track_lots"), rs.getBoolean("track_expiry"), rs.getBoolean("active"),
				rs.getBigDecimal("cost_price"));
	}

}
