package dz.erp.backend.stock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.masterdata.ProductCostPrices;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.CompanyDirectory.DepotInfo;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.stock.StockLots.LotInfo;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stock ledger: the ONLY code that writes stock_move, and the only one that changes the CMUP. Public API of
 * the stock module: a document that moves stock (reception, transfer, count, later sales) gives its moves here,
 * inside its own validating transaction ({@code MANDATORY}), so number + document + moves + CMUP are committed
 * together or not at all.
 * <p>
 * What it does for a batch of moves:
 * <ol>
 *   <li>sorts them by product_id, then lot_id (then depot, line): every transaction takes its row locks in the
 *       same order, so two documents touching the same products can't deadlock (CLAUDE.md);</li>
 *   <li>for an IN move that changes the CMUP: locks the product row ({@link ProductCostPrices#lockAndGet}), reads
 *       the stock of ALL depots before the move, inserts the move, computes the new CMUP ({@link Cmup#afterIn}) and
 *       saves it. A concurrent reception of the same product waits on the product lock, so the second one reads
 *       the stock and the CMUP the first one committed;</li>
 *   <li>for any other move: the move carries the current CMUP as its unit_cost; the CMUP does not change.</li>
 * </ol>
 * stock_level is never written here: the database trigger does it, and refuses an OUT move that would leave a level
 * below 0 (unless the company allows negative stock). That error comes back as a clean 409 INSUFFICIENT_STOCK.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class StockLedger {

	/** stock_move rows are locked in this order (CLAUDE.md: by product_id, then lot_id). */
	static final Comparator<StockMoveRequest> LOCK_ORDER = Comparator.comparingLong(StockMoveRequest::productId)
		.thenComparing(StockMoveRequest::lotId, Comparator.nullsFirst(Comparator.naturalOrder()))
		.thenComparingLong(StockMoveRequest::depotId)
		.thenComparingLong(StockMoveRequest::sourceLineId)
		.thenComparing(StockMoveRequest::type);

	private static final Pattern RESULTING_QUANTITY = Pattern.compile("resulting_quantity=(-?[0-9.]+)");

	private final JdbcClient jdbc;

	private final EntityManager entityManager;

	private final ProductCatalog catalog;

	private final ProductCostPrices costPrices;

	private final CompanyDirectory companies;

	private final StockLots lots;

	StockLedger(JdbcClient jdbc, EntityManager entityManager, ProductCatalog catalog, ProductCostPrices costPrices,
			CompanyDirectory companies, StockLots lots) {
		this.jdbc = jdbc;
		this.entityManager = entityManager;
		this.catalog = catalog;
		this.costPrices = costPrices;
		this.companies = companies;
		this.lots = lots;
	}

	/** An existing move, as read back for a reversal. */
	private record Original(long id, long depotId, long productId, Long lotId, MoveType type, BigDecimal quantity,
			BigDecimal unitCost, long sourceLineId) {
	}

	/** What the error message needs, loaded BEFORE the inserts (after a database error no query can run). */
	private record Names(Map<Long, ProductInfo> products, Map<Long, DepotInfo> depots, Map<Long, LotInfo> lots) {
	}

	// ---------- record ----------

	/**
	 * Inserts the moves of one document (sorted, see the class comment) and updates the CMUP.
	 *
	 * @return the rows written, in insertion order
	 * @throws ApiException 400 LOT_REQUIRED (tracked product without lot), 409 INSUFFICIENT_STOCK
	 */
	public List<RecordedMove> record(List<StockMoveRequest> requests) {
		entityManager.flush();                       // the document lines (JPA) must exist before the moves point to them
		List<StockMoveRequest> sorted = requests.stream().sorted(LOCK_ORDER).toList();
		Names names = names(sorted.stream().map(StockMoveRequest::productId).toList(),
				sorted.stream().map(StockMoveRequest::depotId).toList(),
				sorted.stream().map(StockMoveRequest::lotId).toList());
		for (StockMoveRequest request : sorted) {
			ProductInfo product = names.products().get(request.productId());
			if (product == null) {
				throw new IllegalArgumentException("product " + request.productId() + " is not one of the company's");
			}
			if (product.needsLot() && request.lotId() == null) {
				throw StockLots.lotRequired("lotId", product);
			}
		}

		Map<Long, BigDecimal> cmups = new HashMap<>();
		List<RecordedMove> written = new ArrayList<>(sorted.size());
		for (StockMoveRequest request : sorted) {
			long productId = request.productId();
			BigDecimal signed = request.type().isIn() ? request.quantity() : request.quantity().negate();
			if (request.type().updatesCmup()) {
				BigDecimal cmup = costPrices.lockAndGet(productId);
				BigDecimal stockBefore = companyStock(productId);
				BigDecimal unitCost = request.type().hasOwnCost() ? request.unitCost() : cmup;
				BigDecimal newCmup = Cmup.afterIn(stockBefore, cmup, request.quantity(), unitCost);
				long id = insert(request, signed, unitCost, null, names);
				if (newCmup.compareTo(cmup) != 0) {
					costPrices.set(productId, newCmup);
				}
				cmups.put(productId, newCmup);
				written.add(recorded(id, request, signed, unitCost, newCmup, null));
			}
			else {
				BigDecimal cmup = cmups.computeIfAbsent(productId, this::currentCmup);
				long id = insert(request, signed, cmup, null, names);
				written.add(recorded(id, request, signed, cmup, cmup, null));
			}
		}
		return written;
	}

	// ---------- reverse ----------

	/**
	 * Cancels every move of these source lines with an exact reversal row: same depot, product, lot, move type,
	 * source line and unit cost, opposite quantity, {@code reversal_of_move_id} = the original. Moves already
	 * reversed are skipped. Sorted like {@link #record}.
	 * <p>
	 * CMUP: the cancellation of an IN move that had changed the CMUP takes it out of the average again
	 * ({@link Cmup#afterCancelledIn}); any other reversal leaves the CMUP unchanged.
	 *
	 * @throws ApiException 409 INSUFFICIENT_STOCK when the goods have already left (e.g. sold)
	 */
	public List<RecordedMove> reverse(MoveSource source, Collection<Long> lineIds) {
		entityManager.flush();
		if (lineIds.isEmpty()) {
			return List.of();
		}
		List<Original> originals = jdbc.sql("""
				SELECT m.id, m.depot_id, m.product_id, m.lot_id, m.move_type, m.quantity, m.unit_cost,
				       m.%s AS line_id
				  FROM stock_move m
				 WHERE m.company_id = :company AND m.%s IN (:lines) AND m.reversal_of_move_id IS NULL
				   AND NOT EXISTS (SELECT 1 FROM stock_move r WHERE r.reversal_of_move_id = m.id)
				 ORDER BY m.product_id, m.lot_id NULLS FIRST, m.depot_id, line_id, m.move_type, m.id""".formatted(
					source.column(), source.column()))
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(lineIds))
			.query((rs, i) -> new Original(rs.getLong("id"), rs.getLong("depot_id"), rs.getLong("product_id"),
					rs.getObject("lot_id", Long.class), MoveType.valueOf(rs.getString("move_type")),
					rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"), rs.getLong("line_id")))
			.list();
		Names names = names(originals.stream().map(Original::productId).toList(),
				originals.stream().map(Original::depotId).toList(), originals.stream().map(Original::lotId).toList());

		List<RecordedMove> written = new ArrayList<>(originals.size());
		for (Original o : originals) {
			StockMoveRequest reversal = new StockMoveRequest(o.depotId(), o.productId(), o.lotId(), o.type(),
					o.quantity().abs(), o.unitCost(), source, o.sourceLineId());
			BigDecimal signed = o.quantity().negate();
			BigDecimal cmupAfter;
			if (o.type().updatesCmup() && o.quantity().signum() > 0) {
				BigDecimal cmup = costPrices.lockAndGet(o.productId());
				BigDecimal stock = companyStock(o.productId());
				cmupAfter = Cmup.afterCancelledIn(stock, cmup, o.quantity(), o.unitCost());
				long id = insert(reversal, signed, o.unitCost(), o.id(), names);
				if (cmupAfter.compareTo(cmup) != 0) {
					costPrices.set(o.productId(), cmupAfter);
				}
				written.add(recorded(id, reversal, signed, o.unitCost(), cmupAfter, o.id()));
			}
			else {
				long id = insert(reversal, signed, o.unitCost(), o.id(), names);
				cmupAfter = currentCmup(o.productId());
				written.add(recorded(id, reversal, signed, o.unitCost(), cmupAfter, o.id()));
			}
		}
		return written;
	}

	// ---------- reads ----------

	/** Current quantity of one depot + product + lot (0 if no move yet). */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public BigDecimal quantity(long depotId, long productId, Long lotId) {
		return jdbc.sql("""
				SELECT COALESCE(SUM(quantity), 0) FROM stock_level
				 WHERE company_id = ? AND depot_id = ? AND product_id = ? AND lot_id IS NOT DISTINCT FROM ?""")
			.params(CompanyScope.current().companyId(), depotId, productId, lotId)
			.query(BigDecimal.class)
			.single();
	}

	/** Quantity of the product in ALL depots of the company (all lots): the "stock before" of the CMUP formula. */
	@Transactional(propagation = Propagation.REQUIRED, readOnly = true)
	public BigDecimal companyStock(long productId) {
		return jdbc.sql("SELECT COALESCE(SUM(quantity), 0) FROM stock_level WHERE company_id = ? AND product_id = ?")
			.params(CompanyScope.current().companyId(), productId)
			.query(BigDecimal.class)
			.single();
	}

	// ---------- helpers ----------

	private BigDecimal currentCmup(long productId) {
		return catalog.product(productId).map(ProductInfo::costPrice)
			.orElseThrow(() -> new IllegalArgumentException("product " + productId + " is not one of the company's"));
	}

	private Names names(List<Long> productIds, List<Long> depotIds, List<Long> lotIds) {
		return new Names(catalog.products(productIds), companies.depots(depotIds.stream().distinct().toList()),
				lots.lots(lotIds));
	}

	private long insert(StockMoveRequest move, BigDecimal signedQuantity, BigDecimal unitCost, Long reversalOf,
			Names names) {
		CompanyScope scope = CompanyScope.current();
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		try {
			return jdbc.sql("""
					INSERT INTO stock_move (tenant_id, company_id, depot_id, product_id, lot_id, move_type, quantity,
					                        unit_cost, %s, reversal_of_move_id, created_by)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					RETURNING id""".formatted(move.source().column()))
				.params(scope.tenantId().value(), scope.companyId(), move.depotId(), move.productId(), move.lotId(),
						move.type().name(), signedQuantity, unitCost, move.sourceLineId(), reversalOf, userId)
				.query(Long.class)
				.single();
		}
		catch (DataAccessException ex) {
			String message = String.valueOf(ex.getMostSpecificCause().getMessage());
			if (message.contains("INSUFFICIENT_STOCK")) {
				throw insufficientStock(move, signedQuantity, message, names);
			}
			throw ex;
		}
	}

	/**
	 * 409 INSUFFICIENT_STOCK with what the user needs to fix it: which product, depot and lot, how much was there
	 * and how much would be left. The trigger's DETAIL gives the resulting quantity.
	 */
	private static ApiException insufficientStock(StockMoveRequest move, BigDecimal signedQuantity, String message,
			Names names) {
		Map<String, Object> details = new LinkedHashMap<>();
		ProductInfo product = names.products().get(move.productId());
		DepotInfo depot = names.depots().get(move.depotId());
		LotInfo lot = move.lotId() == null ? null : names.lots().get(move.lotId());
		details.put("productId", move.productId());
		details.put("productCode", product == null ? null : product.code());
		details.put("depotId", move.depotId());
		details.put("depotCode", depot == null ? null : depot.code());
		details.put("lotId", move.lotId());
		details.put("lotNumber", lot == null ? null : lot.lotNumber());
		details.put("requestedQuantity", signedQuantity.negate());
		Matcher matcher = RESULTING_QUANTITY.matcher(message);
		if (matcher.find()) {
			BigDecimal resulting = new BigDecimal(matcher.group(1));
			details.put("resultingQuantity", resulting);
			details.put("availableQuantity", resulting.subtract(signedQuantity));
		}
		details.values().removeIf(Objects::isNull);
		return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
				"Stock insuffisant pour " + (product == null ? "ce produit" : product.code())
						+ (depot == null ? "" : " au dépôt " + depot.code()) + ".",
				details);
	}

	private static RecordedMove recorded(long id, StockMoveRequest r, BigDecimal signed, BigDecimal unitCost,
			BigDecimal cmupAfter, Long reversalOf) {
		return new RecordedMove(id, r.type(), r.source(), r.sourceLineId(), r.depotId(), r.productId(), r.lotId(),
				signed, unitCost, cmupAfter, reversalOf);
	}

}
