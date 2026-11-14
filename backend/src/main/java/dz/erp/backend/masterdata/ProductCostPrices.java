package dz.erp.backend.masterdata;

import java.math.BigDecimal;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CMUP (product.cost_price). The column belongs to the master-data table, but its VALUE is owned by the stock
 * module (BLUEPRINT Group 5: "updated by the stock module on each IN move"). This class is the only way to change
 * it: {@link #set} is the ONE public setter, and only the stock module calls it. The product API never writes it
 * (the JPA mapping is read-only).
 * <p>
 * Both methods run inside the caller's transaction ({@code MANDATORY}).
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ProductCostPrices {

	private final JdbcClient jdbc;

	ProductCostPrices(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Locks the product row ({@code SELECT ... FOR UPDATE}) until the end of the transaction and returns its CMUP.
	 * A second transaction calling this for the same product waits here until the first commits, then reads the
	 * new CMUP: that is how two receptions of the same product at the same moment are computed one after the other.
	 *
	 * @throws IllegalStateException if the product is not one of the current company's (callers check it before)
	 */
	public BigDecimal lockAndGet(long productId) {
		return jdbc.sql("SELECT cost_price FROM product WHERE company_id = ? AND id = ? FOR UPDATE")
			.params(CompanyScope.current().companyId(), productId)
			.query(BigDecimal.class)
			.optional()
			.orElseThrow(() -> new IllegalStateException("product " + productId + " not found in the current company"));
	}

	/**
	 * Sets the CMUP. ONLY for the stock module, after {@link #lockAndGet} in the same transaction.
	 * updated_at / updated_by are not changed: this is a computed value, not an edit of the product by a user.
	 *
	 * @param costPrice >= 0, at most 4 decimals (NUMERIC(18,4))
	 */
	public void set(long productId, BigDecimal costPrice) {
		if (costPrice == null || costPrice.signum() < 0 || costPrice.stripTrailingZeros().scale() > 4) {
			throw new IllegalArgumentException("cost price must be >= 0 with at most 4 decimals, got " + costPrice);
		}
		int updated = jdbc.sql("UPDATE product SET cost_price = ? WHERE company_id = ? AND id = ?")
			.params(costPrice, CompanyScope.current().companyId(), productId)
			.update();
		if (updated != 1) {
			throw new IllegalStateException("product " + productId + " not found in the current company");
		}
	}

}
