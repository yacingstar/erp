package dz.erp.backend.stock;

/**
 * stock_move.move_type. {@code *_IN} moves add stock (positive quantity), {@code *_OUT} moves remove it.
 * <p>
 * Which unit cost a move carries (stock_move.unit_cost) and whether it changes the CMUP (BLUEPRINT Group 5):
 * <ul>
 *   <li>PURCHASE_IN, INITIAL_IN, SALE_RETURN_IN: their own cost (given by the caller); they change the CMUP with
 *       the weighted-average formula;</li>
 *   <li>ADJUSTMENT_IN: the current CMUP (goods found at a count are valued at the average cost): goes through the
 *       formula too, which leaves the CMUP unchanged;</li>
 *   <li>TRANSFER_IN: the current CMUP, never touches the CMUP (company stock does not change);</li>
 *   <li>every OUT move: the current CMUP; an OUT never changes the CMUP.</li>
 * </ul>
 */
public enum MoveType {

	PURCHASE_IN(true, true, true),
	SALE_RETURN_IN(true, true, true),
	INITIAL_IN(true, true, true),
	ADJUSTMENT_IN(true, false, true),
	TRANSFER_IN(true, false, false),
	PURCHASE_RETURN_OUT(false, false, false),
	SALE_OUT(false, false, false),
	TRANSFER_OUT(false, false, false),
	ADJUSTMENT_OUT(false, false, false);

	private final boolean in;

	private final boolean ownCost;

	private final boolean updatesCmup;

	MoveType(boolean in, boolean ownCost, boolean updatesCmup) {
		this.in = in;
		this.ownCost = ownCost;
		this.updatesCmup = updatesCmup;
	}

	/** True for moves that add stock. */
	public boolean isIn() {
		return in;
	}

	/** True when the caller gives the unit cost; otherwise the move carries the current CMUP. */
	public boolean hasOwnCost() {
		return ownCost;
	}

	/** True when the move goes through the CMUP formula. */
	public boolean updatesCmup() {
		return updatesCmup;
	}

}
