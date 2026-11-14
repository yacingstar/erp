package dz.erp.backend.stock.transfer;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** One line of a transfer: product (+ packaging, + lot), quantity in the packaging and in the base unit. */
@Entity
@Table(name = "stock_transfer_line")
public class StockTransferLine extends CompanyScopedEntity {

	@Column(name = "transfer_id", nullable = false, updatable = false)
	private long transferId;

	@Column(name = "line_no", nullable = false)
	private int lineNo;

	@Column(name = "product_id", nullable = false)
	private long productId;

	@Column(name = "packaging_id")
	private Long packagingId;

	@Column(name = "lot_id")
	private Long lotId;

	@Column(name = "quantity", nullable = false, precision = 18, scale = 3)
	private BigDecimal quantity;

	@Column(name = "qty_base", nullable = false, precision = 18, scale = 3)
	private BigDecimal qtyBase;

	protected StockTransferLine() {
	}

	StockTransferLine(CompanyScope scope, long transferId, int lineNo, long productId, Long packagingId, Long lotId,
			BigDecimal quantity, BigDecimal qtyBase) {
		super(scope);
		this.transferId = transferId;
		this.lineNo = lineNo;
		this.productId = productId;
		this.packagingId = packagingId;
		this.lotId = lotId;
		this.quantity = quantity;
		this.qtyBase = qtyBase;
	}

	long getTransferId() {
		return transferId;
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

	BigDecimal getQuantity() {
		return quantity;
	}

	BigDecimal getQtyBase() {
		return qtyBase;
	}

}
