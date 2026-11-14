package dz.erp.backend.stock;

import java.util.Collection;
import java.util.Map;

/**
 * Tells the stock module which document a move's source line belongs to, for the stock card ("BR-2026-00012").
 * <p>
 * The stock module can't read the purchase or sales tables (module boundaries), and it can't call the purchases
 * module either: purchases already depends on stock, so stock → purchases would be a dependency CYCLE. Instead the
 * other modules implement this interface (a Spring bean); stock asks every resolver bean for the kinds it knows.
 * Dependencies stay one-way: purchases → stock.
 */
public interface StockMoveSourceResolver {

	/** The kind of line this resolver knows. */
	MoveSource source();

	/** For each line id of the CURRENT company found: its document. Unknown ids are left out. */
	Map<Long, SourceDocument> resolve(Collection<Long> lineIds);

	/**
	 * @param type e.g. PURCHASE_RECEIPT, STOCK_TRANSFER, INVENTORY_COUNT
	 * @param number the legal number (null for a document that has none)
	 */
	record SourceDocument(String type, long id, String number) {
	}

}
