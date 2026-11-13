package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A packaging of a product ("Carton de 12"): {@code qtyPerPackage} base units, with its own barcode. */
@Entity
@Table(name = "product_packaging")
public class ProductPackaging extends ArchivableEntity {

	@Column(name = "product_id", nullable = false, updatable = false)
	private Long productId;

	@Column(name = "name", nullable = false)
	private String name;

	/** In the product's base unit, > 0 (e.g. 12 bottles per carton). */
	@Column(name = "qty_per_package", nullable = false, precision = 18, scale = 3)
	private BigDecimal qtyPerPackage;

	@Column(name = "barcode")
	private String barcode;

	protected ProductPackaging() {
	}

	public ProductPackaging(CompanyScope scope, long productId, String name, BigDecimal qtyPerPackage, String barcode) {
		super(scope);
		this.productId = productId;
		change(name, qtyPerPackage, barcode);
	}

	public void change(String name, BigDecimal qtyPerPackage, String barcode) {
		this.name = name;
		this.qtyPerPackage = qtyPerPackage;
		this.barcode = barcode;
	}

	public Long getProductId() {
		return productId;
	}

	public String getName() {
		return name;
	}

	public BigDecimal getQtyPerPackage() {
		return qtyPerPackage;
	}

	public String getBarcode() {
		return barcode;
	}

}
