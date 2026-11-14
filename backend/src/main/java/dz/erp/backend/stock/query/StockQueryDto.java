package dz.erp.backend.stock.query;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import dz.erp.backend.shared.web.PageResponse;

/** JSON shapes of the read-only stock endpoints. Costs are null, so absent, without masterdata.cost.view. */
public final class StockQueryDto {

	private StockQueryDto() {
	}

	// ---------- levels ----------

	/** One depot + product, with its lots (non-zero ones, earliest expiry first). */
	public record LevelItem(long depotId, String depotCode, long productId, String productCode, String nameFr,
			String nameAr, String baseUnitCode, BigDecimal quantity, BigDecimal minStock, boolean belowMin,
			List<LotQuantity> lots) {
	}

	public record LotQuantity(long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity) {
	}

	// ---------- stock card ----------

	public record DepotQuantity(long depotId, String depotCode, BigDecimal quantity) {
	}

	/**
	 * @param balance  the depot's quantity right after this move (running balance per depot)
	 * @param unitCost only with masterdata.cost.view
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CardMove(long id, Instant moveDate, long depotId, String depotCode, String moveType,
			BigDecimal quantity, BigDecimal balance, Long lotId, String lotNumber, LocalDate expiryDate,
			BigDecimal unitCost, Source source, Long reversalOfMoveId) {
	}

	/** The document line the move comes from; documentType / documentId / number when the owning module knows it. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Source(String kind, long lineId, String documentType, Long documentId, String number) {
	}

	/**
	 * @param openingBalances per depot, before {@code from} (empty without {@code from})
	 * @param closingBalances per depot, at the end of {@code to} (or now)
	 */
	public record StockCard(long productId, String productCode, String nameFr, String baseUnitCode, LocalDate from,
			LocalDate to, List<DepotQuantity> openingBalances, List<DepotQuantity> closingBalances,
			PageResponse<CardMove> moves) {
	}

	// ---------- valuation ----------

	/** @param value round(quantity x cmup, 2) */
	public record ValuationItem(long productId, String productCode, String nameFr, String baseUnitCode,
			BigDecimal quantity, BigDecimal cmup, BigDecimal value) {
	}

	/** One page of products + the total value of ALL products (not only this page). */
	public record Valuation(List<ValuationItem> items, int page, int size, long totalItems, int totalPages,
			BigDecimal totalValue) {
	}

	// ---------- lots of a product in a depot ----------

	/** @param expired expiry date before today (Algiers): FEFO never suggests it */
	public record LotInDepot(long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity,
			boolean expired) {
	}

	// ---------- FEFO ----------

	/** @param quantity what to take from this lot */
	public record FefoLot(long lotId, String lotNumber, LocalDate expiryDate, BigDecimal available,
			BigDecimal quantity) {
	}

	/**
	 * @param shortfall      what the non-expired lots can't cover (0 when fully covered)
	 * @param expiredQuantity stock of lots already expired: never suggested
	 */
	public record Fefo(long productId, long depotId, BigDecimal requested, List<FefoLot> lots, BigDecimal covered,
			BigDecimal shortfall, BigDecimal expiredQuantity) {
	}

}
