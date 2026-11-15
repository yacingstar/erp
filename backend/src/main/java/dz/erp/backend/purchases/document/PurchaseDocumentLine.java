package dz.erp.backend.purchases.document;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * One line of a purchase document. description, unit price HT and TVA rate are snapshots of the moment the line
 * was typed: later changes to the product never alter it. {@code qtyBase} (base unit) is what the stock uses;
 * {@code unitCost} is set at validation (BLUEPRINT Group 4 unit cost rule, or the CMUP of a return).
 */
@Entity
@Table(name = "purchase_document_line")
public class PurchaseDocumentLine extends CompanyScopedEntity {

	@Column(name = "document_id", nullable = false, updatable = false)
	private long documentId;

	@Column(name = "line_no", nullable = false)
	private int lineNo;

	@Column(name = "product_id", nullable = false)
	private long productId;

	@Column(name = "packaging_id")
	private Long packagingId;

	@Column(name = "lot_id")
	private Long lotId;

	@Column(name = "description", nullable = false)
	private String description;

	/** The product's Arabic name (snapshot, taken again at validation); null = Arabic documents print description. */
	@Column(name = "description_ar")
	private String descriptionAr;

	@Column(name = "quantity", nullable = false, precision = 18, scale = 3)
	private BigDecimal quantity;

	@Column(name = "qty_base", nullable = false, precision = 18, scale = 3)
	private BigDecimal qtyBase;

	@Column(name = "unit_price_ht", nullable = false, precision = 18, scale = 4)
	private BigDecimal unitPriceHt;

	@Column(name = "discount_pct", nullable = false, precision = 5, scale = 2)
	private BigDecimal discountPct;

	@Column(name = "tax_rate_id", nullable = false)
	private long taxRateId;

	@Column(name = "tax_rate_pct", nullable = false, precision = 5, scale = 2)
	private BigDecimal taxRatePct;

	@Column(name = "line_total_ht", nullable = false, precision = 18, scale = 2)
	private BigDecimal lineTotalHt = BigDecimal.ZERO;

	@Column(name = "landed_cost_amount", nullable = false, precision = 18, scale = 2)
	private BigDecimal landedCostAmount = BigDecimal.ZERO;

	@Column(name = "unit_cost", precision = 18, scale = 4)
	private BigDecimal unitCost;

	@Column(name = "source_line_id")
	private Long sourceLineId;

	protected PurchaseDocumentLine() {
	}

	PurchaseDocumentLine(CompanyScope scope, long documentId, int lineNo, long productId, Long packagingId, Long lotId,
			String description, BigDecimal quantity, BigDecimal qtyBase, BigDecimal unitPriceHt,
			BigDecimal discountPct, long taxRateId, BigDecimal taxRatePct, Long sourceLineId) {
		super(scope);
		this.documentId = documentId;
		this.lineNo = lineNo;
		this.productId = productId;
		this.packagingId = packagingId;
		this.lotId = lotId;
		this.description = description;
		this.quantity = quantity;
		this.qtyBase = qtyBase;
		this.unitPriceHt = unitPriceHt;
		this.discountPct = discountPct;
		this.taxRateId = taxRateId;
		this.taxRatePct = taxRatePct;
		this.sourceLineId = sourceLineId;
	}

	void amounts(BigDecimal lineTotalHt, BigDecimal landedCostAmount) {
		this.lineTotalHt = lineTotalHt;
		this.landedCostAmount = landedCostAmount;
	}

	void unitCost(BigDecimal unitCost) {
		this.unitCost = unitCost;
	}

	/** Sets the Arabic designation snapshot (blank = none). */
	PurchaseDocumentLine descriptionAr(String nameAr) {
		this.descriptionAr = nameAr == null || nameAr.isBlank() ? null : nameAr.trim();
		return this;
	}

	String getDescriptionAr() {
		return descriptionAr;
	}

	long getDocumentId() {
		return documentId;
	}

	int getLineNo() {
		return lineNo;
	}

	long getProductId() {
		return productId;
	}

	Long getPackagingId() {
		return packagingId;
	}

	Long getLotId() {
		return lotId;
	}

	String getDescription() {
		return description;
	}

	BigDecimal getQuantity() {
		return quantity;
	}

	BigDecimal getQtyBase() {
		return qtyBase;
	}

	BigDecimal getUnitPriceHt() {
		return unitPriceHt;
	}

	BigDecimal getDiscountPct() {
		return discountPct;
	}

	long getTaxRateId() {
		return taxRateId;
	}

	BigDecimal getTaxRatePct() {
		return taxRatePct;
	}

	BigDecimal getLineTotalHt() {
		return lineTotalHt;
	}

	BigDecimal getLandedCostAmount() {
		return landedCostAmount;
	}

	BigDecimal getUnitCost() {
		return unitCost;
	}

	Long getSourceLineId() {
		return sourceLineId;
	}

}
