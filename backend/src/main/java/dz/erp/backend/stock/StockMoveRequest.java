package dz.erp.backend.stock;

import java.math.BigDecimal;

/**
 * One stock move a document asks for (see {@link StockLedger#record}).
 *
 * @param quantity     > 0, in the product BASE unit (the line's qty_base); the ledger applies the sign
 * @param unitCost     per base unit, required (>= 0) when {@link MoveType#hasOwnCost()}, ignored otherwise (the move
 *                     then carries the current CMUP)
 * @param lotId        required for products tracked by lot / expiry, null otherwise
 * @param sourceLineId the document line the move comes from
 */
public record StockMoveRequest(long depotId, long productId, Long lotId, MoveType type, BigDecimal quantity,
		BigDecimal unitCost, MoveSource source, long sourceLineId) {

	public StockMoveRequest {
		if (type == null || source == null) {
			throw new IllegalArgumentException("type and source are required");
		}
		if (quantity == null || quantity.signum() <= 0) {
			throw new IllegalArgumentException("quantity must be > 0 (the ledger applies the sign), got " + quantity);
		}
		if (type.hasOwnCost() && (unitCost == null || unitCost.signum() < 0)) {
			throw new IllegalArgumentException(type + " needs a unit cost >= 0, got " + unitCost);
		}
	}

	/** A move that carries the current CMUP (OUT moves, transfers, adjustments). */
	public static StockMoveRequest atCmup(long depotId, long productId, Long lotId, MoveType type, BigDecimal quantity,
			MoveSource source, long sourceLineId) {
		return new StockMoveRequest(depotId, productId, lotId, type, quantity, null, source, sourceLineId);
	}

}
