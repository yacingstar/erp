package dz.erp.backend.stock.count;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * One counted product (+ lot) of a count, quantities in the BASE unit. {@code difference} is computed by the
 * database (counted - expected): read-only here, and the answers compute it in Java (the mapped value is only
 * refreshed when the row is read again).
 */
@Entity
@Table(name = "inventory_count_line")
public class InventoryCountLine extends CompanyScopedEntity {

	@Column(name = "count_id", nullable = false, updatable = false)
	private long countId;

	@Column(name = "line_no", nullable = false)
	private int lineNo;

	@Column(name = "product_id", nullable = false)
	private long productId;

	@Column(name = "lot_id")
	private Long lotId;

	/** System quantity, frozen at validation (0 for INITIAL and for drafts). */
	@Column(name = "expected_qty", nullable = false, precision = 18, scale = 3)
	private BigDecimal expectedQty = BigDecimal.ZERO;

	@Column(name = "counted_qty", nullable = false, precision = 18, scale = 3)
	private BigDecimal countedQty;

	@Column(name = "difference", insertable = false, updatable = false, precision = 18, scale = 3)
	private BigDecimal difference;

	/** INITIAL: the opening cost typed by the user. COUNT: the CMUP at validation. */
	@Column(name = "unit_cost", precision = 18, scale = 4)
	private BigDecimal unitCost;

	@Column(name = "reason")
	private String reason;

	protected InventoryCountLine() {
	}

	InventoryCountLine(CompanyScope scope, long countId, int lineNo, long productId, Long lotId, BigDecimal countedQty,
			BigDecimal unitCost, String reason) {
		super(scope);
		this.countId = countId;
		this.lineNo = lineNo;
		this.productId = productId;
		this.lotId = lotId;
		this.countedQty = countedQty;
		this.unitCost = unitCost;
		this.reason = reason;
	}

	/** COUNT validation: freeze the system quantity and the CMUP used to value the difference. */
	void freeze(BigDecimal expectedQty, BigDecimal unitCost) {
		this.expectedQty = expectedQty;
		this.unitCost = unitCost;
	}

	/** counted - expected (same as the database column). */
	BigDecimal computedDifference() {
		return countedQty.subtract(expectedQty);
	}

	int getLineNo() {
		return lineNo;
	}

	long getProductId() {
		return productId;
	}

	Long getLotId() {
		return lotId;
	}

	BigDecimal getExpectedQty() {
		return expectedQty;
	}

	BigDecimal getCountedQty() {
		return countedQty;
	}

	BigDecimal getUnitCost() {
		return unitCost;
	}

	String getReason() {
		return reason;
	}

}
