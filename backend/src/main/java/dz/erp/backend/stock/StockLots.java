package dz.erp.backend.stock;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lots (stock_lot): lot number + expiry date of a product. Public API of the stock module (purchases use it for the
 * lot typed on a reception line).
 * <p>
 * Rules (BLUEPRINT Group 5 + this step):
 * <ul>
 *   <li>a product tracked by lot ({@code track_lots}) or by expiry ({@code track_expiry}) needs a lot on every
 *       stock line: LOT_REQUIRED (a lot carries the expiry, so expiry tracking needs a lot too);</li>
 *   <li>a product tracked by expiry needs the expiry date: EXPIRY_REQUIRED;</li>
 *   <li>a product tracked by neither must not get a lot: LOT_NOT_TRACKED;</li>
 *   <li>the same lot number of the same product is ONE lot: typing it again finds it (find-or-create). A different
 *       expiry for an existing lot is refused: LOT_EXPIRY_MISMATCH (a lot without expiry gets the one typed).</li>
 * </ul>
 */
@Service
@Transactional
public class StockLots {

	public record LotInfo(long id, long productId, String lotNumber, LocalDate expiryDate) {
	}

	private final JdbcClient jdbc;

	StockLots(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The lot for a stock line typed by a user, created if it does not exist yet.
	 *
	 * @param product   the line's product (already checked by the caller: this company's, active)
	 * @param lotNumber as typed (trimmed here; null/blank = none)
	 * @param field     the request field, for the error ("lines[2].lotNumber")
	 * @return the lot id, or null for a product without lot tracking
	 */
	public Long resolve(ProductInfo product, String lotNumber, LocalDate expiryDate, String field) {
		String number = Inputs.clean(lotNumber);
		if (!product.needsLot()) {
			if (number != null || expiryDate != null) {
				throw lotNotTracked(field, product);
			}
			return null;
		}
		if (number == null) {
			throw lotRequired(field, product);
		}
		if (number.length() > FieldLimits.CODE) {
			throw Errors.validation(field, "50 caractères au maximum");
		}
		if (product.trackExpiry() && expiryDate == null) {
			throw Errors.badRequest("EXPIRY_REQUIRED", "La date de péremption est obligatoire pour ce produit.",
					Map.of("field", field, "productId", product.id(), "productCode", product.code()));
		}
		return findOrCreate(product.id(), number, expiryDate, field).id();
	}

	/**
	 * An EXISTING lot chosen on a line (transfers, sales): it must belong to the product; a lot is required for a
	 * tracked product and refused for another one.
	 *
	 * @return the lot id, or null for a product without lot tracking
	 */
	public Long requireLotOfProduct(ProductInfo product, Long lotId, String field) {
		if (!product.needsLot()) {
			if (lotId != null) {
				throw lotNotTracked(field, product);
			}
			return null;
		}
		if (lotId == null) {
			throw lotRequired(field, product);
		}
		LotInfo lot = lots(List.of(lotId)).get(lotId);
		if (lot == null || lot.productId() != product.id()) {
			throw Errors.invalidReference(field, lotId);
		}
		return lot.id();
	}

	/** The lots of the current company among {@code ids}, by id. */
	@Transactional(readOnly = true)
	public Map<Long, LotInfo> lots(Collection<Long> ids) {
		Map<Long, LotInfo> result = new HashMap<>();
		List<Long> wanted = ids.stream().filter(Objects::nonNull).distinct().toList();
		if (wanted.isEmpty()) {
			return result;
		}
		jdbc.sql("SELECT id, product_id, lot_number, expiry_date FROM stock_lot WHERE company_id = :company AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("ids", wanted)
			.query((rs, i) -> new LotInfo(rs.getLong("id"), rs.getLong("product_id"), rs.getString("lot_number"),
					rs.getObject("expiry_date", LocalDate.class)))
			.list()
			.forEach(l -> result.put(l.id(), l));
		return result;
	}

	/** Also used by the ledger: a tracked product's move needs a lot. */
	static ApiException lotRequired(String field, ProductInfo product) {
		return Errors.badRequest("LOT_REQUIRED", "Le numéro de lot est obligatoire pour ce produit.",
				Map.of("field", field, "productId", product.id(), "productCode", product.code()));
	}

	private static ApiException lotNotTracked(String field, ProductInfo product) {
		return Errors.badRequest("LOT_NOT_TRACKED", "Ce produit n'est pas suivi par lot.",
				Map.of("field", field, "productId", product.id(), "productCode", product.code()));
	}

	/**
	 * INSERT ... ON CONFLICT DO NOTHING: two receptions typing the same new lot at the same moment both end up
	 * with the one lot (the second waits for the first's insert, then finds it).
	 */
	private LotInfo findOrCreate(long productId, String lotNumber, LocalDate expiryDate, String field) {
		CompanyScope scope = CompanyScope.current();
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		jdbc.sql("""
				INSERT INTO stock_lot (tenant_id, company_id, product_id, lot_number, expiry_date, created_by, updated_by)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT ON CONSTRAINT stock_lot_company_product_lot_number_uq DO NOTHING""")
			.params(scope.tenantId().value(), scope.companyId(), productId, lotNumber, expiryDate, userId, userId)
			.update();
		LotInfo lot = jdbc.sql("""
				SELECT id, product_id, lot_number, expiry_date FROM stock_lot
				 WHERE company_id = ? AND product_id = ? AND lot_number = ?""")
			.params(scope.companyId(), productId, lotNumber)
			.query((rs, i) -> new LotInfo(rs.getLong("id"), rs.getLong("product_id"), rs.getString("lot_number"),
					rs.getObject("expiry_date", LocalDate.class)))
			.single();
		if (expiryDate != null && lot.expiryDate() == null) {
			jdbc.sql("UPDATE stock_lot SET expiry_date = ?, updated_at = now(), updated_by = ? WHERE id = ?")
				.params(expiryDate, userId, lot.id())
				.update();
			return new LotInfo(lot.id(), productId, lotNumber, expiryDate);
		}
		if (expiryDate != null && !expiryDate.equals(lot.expiryDate())) {
			throw new ApiException(HttpStatus.CONFLICT, "LOT_EXPIRY_MISMATCH",
					"Ce lot existe déjà avec une autre date de péremption.",
					Map.of("field", field, "lotNumber", lotNumber, "expiryDate", lot.expiryDate().toString()));
		}
		return lot;
	}

}
