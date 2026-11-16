package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * A product. References (family, base unit, TVA rate) are plain id columns: see {@code CompanyScopedEntity}.
 * <p>
 * {@code cost_price} (CMUP) belongs to the stock module: this mapping can READ it but never writes it
 * ({@code insertable = false, updatable = false}). On insert the database default (0) applies, and
 * {@code @Generated} makes Hibernate read that value back right after the INSERT.
 */
@Entity
@Table(name = "product")
public class Product extends ArchivableEntity {

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "barcode")
	private String barcode;

	@Column(name = "name_fr", nullable = false)
	private String nameFr;

	@Column(name = "name_ar")
	private String nameAr;

	@Column(name = "family_id")
	private Long familyId;

	@Column(name = "base_unit_id", nullable = false)
	private Long baseUnitId;

	@Column(name = "tax_rate_id", nullable = false)
	private Long taxRateId;

	@Generated
	@Column(name = "cost_price", insertable = false, updatable = false, precision = 18, scale = 4)
	private BigDecimal costPrice;

	@Column(name = "min_stock", nullable = false, precision = 18, scale = 3)
	private BigDecimal minStock;

	@Column(name = "track_lots", nullable = false)
	private boolean trackLots;

	@Column(name = "track_expiry", nullable = false)
	private boolean trackExpiry;

	@Column(name = "notes")
	private String notes;

	/** Optimistic locking (V22): +1 at every save of the product form, of its price grid, or by an import. */
	@Column(name = "version", nullable = false)
	private long version;

	protected Product() {
	}

	public Product(CompanyScope scope, ProductData data) {
		super(scope);
		apply(data);
	}

	/** Takes every editable field from {@code data} (PUT = the whole product). */
	public void apply(ProductData data) {
		this.version++;
		this.code = data.code();
		this.barcode = data.barcode();
		this.nameFr = data.nameFr();
		this.nameAr = data.nameAr();
		this.familyId = data.familyId();
		this.baseUnitId = data.baseUnitId();
		this.taxRateId = data.taxRateId();
		this.minStock = data.minStock() == null ? BigDecimal.ZERO : data.minStock();
		this.trackLots = data.trackLots();
		this.trackExpiry = data.trackExpiry();
		this.notes = data.notes();
	}

	public String getCode() {
		return code;
	}

	public String getBarcode() {
		return barcode;
	}

	public String getNameFr() {
		return nameFr;
	}

	public String getNameAr() {
		return nameAr;
	}

	public Long getFamilyId() {
		return familyId;
	}

	public Long getBaseUnitId() {
		return baseUnitId;
	}

	public Long getTaxRateId() {
		return taxRateId;
	}

	/** Read-only here (stock module). Only shown to users with masterdata.cost.view. */
	public long getVersion() {
		return version;
	}

	/** The price grid was saved: it is part of the product's version (V22). */
	void touch() {
		this.version++;
	}

	public BigDecimal getCostPrice() {
		return costPrice;
	}

	public BigDecimal getMinStock() {
		return minStock;
	}

	public boolean isTrackLots() {
		return trackLots;
	}

	public boolean isTrackExpiry() {
		return trackExpiry;
	}

	public String getNotes() {
		return notes;
	}

}
