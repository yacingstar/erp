package dz.erp.backend.stock;

import java.math.BigDecimal;

/**
 * A stock_move row written by {@link StockLedger}.
 *
 * @param quantity  signed (+ in, - out), base unit
 * @param unitCost  the cost the move carries (its own cost, or the CMUP of that moment)
 * @param cmupAfter the product's CMUP right after this move
 */
public record RecordedMove(long moveId, MoveType type, MoveSource source, long sourceLineId, long depotId,
		long productId, Long lotId, BigDecimal quantity, BigDecimal unitCost, BigDecimal cmupAfter,
		Long reversalOfMoveId) {
}
