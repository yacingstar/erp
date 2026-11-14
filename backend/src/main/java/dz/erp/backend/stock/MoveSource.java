package dz.erp.backend.stock;

/**
 * Which kind of document line a stock move comes from: every move points to exactly ONE line (stock_move has one
 * column per kind, exactly one is set).
 */
public enum MoveSource {

	SALES_LINE("sales_line_id"),
	PURCHASE_LINE("purchase_line_id"),
	TRANSFER_LINE("transfer_line_id"),
	INVENTORY_LINE("inventory_line_id");

	private final String column;

	MoveSource(String column) {
		this.column = column;
	}

	/** The stock_move column holding the line id (a fixed name, safe to put in SQL). */
	String column() {
		return column;
	}

}
