package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * One cell of the price grid: the HT price of a product for one price level, per base unit ({@code packagingId}
 * null) or per packaging. No row = no price set. Not master data itself (no active flag): removing a price
 * deletes its row.
 */
@Entity
@Table(name = "product_price")
public class ProductPrice extends CompanyScopedEntity {

	@Column(name = "product_id", nullable = false, updatable = false)
	private Long productId;

	@Column(name = "price_level_id", nullable = false, updatable = false)
	private Long priceLevelId;

	@Column(name = "packaging_id", updatable = false)
	private Long packagingId;

	@Column(name = "price_ht", nullable = false, precision = 18, scale = 4)
	private BigDecimal priceHt;

	protected ProductPrice() {
	}

	public ProductPrice(CompanyScope scope, long productId, long priceLevelId, Long packagingId, BigDecimal priceHt) {
		super(scope);
		this.productId = productId;
		this.priceLevelId = priceLevelId;
		this.packagingId = packagingId;
		this.priceHt = priceHt;
	}

	public void changePrice(BigDecimal priceHt) {
		this.priceHt = priceHt;
	}

	public Long getProductId() {
		return productId;
	}

	public Long getPriceLevelId() {
		return priceLevelId;
	}

	public Long getPackagingId() {
		return packagingId;
	}

	public BigDecimal getPriceHt() {
		return priceHt;
	}

}
