package dz.erp.backend.stock.count;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.masterdata.ProductCostPrices;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.CompanyDirectory.DepotInfo;
import dz.erp.backend.platform.DocumentNumbering;
import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.MoveType;
import dz.erp.backend.stock.StockLedger;
import dz.erp.backend.stock.StockLots;
import dz.erp.backend.stock.StockLots.LotInfo;
import dz.erp.backend.stock.StockMoveRequest;
import dz.erp.backend.stock.common.StockAccess;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inventory counts of one depot (BLUEPRINT Group 5).
 * <ul>
 *   <li>INITIAL (opening stock): each line = counted quantity + unit cost (typing costs needs
 *       masterdata.cost.view). Validation creates INITIAL_IN moves at those costs, which set the CMUP through the
 *       normal formula (stock 0 before → CMUP = the typed cost);</li>
 *   <li>COUNT: validation freezes {@code expected_qty} from stock_level and creates ADJUSTMENT_IN / ADJUSTMENT_OUT
 *       moves for the differences, valued at the current CMUP (which therefore does not change);</li>
 *   <li>no cancel: a wrong count is corrected by a new count. One line per product + lot (DUPLICATE_LINE).</li>
 * </ul>
 * COUNT validation locks the counted products' rows first (by product id), so a reception of the same product
 * can't slip in between "read the system quantity" and "write the adjustment".
 */
@Service
@Transactional
public class InventoryCountService {

	public static final Map<String, String> SORTABLE = Map.of("docDate", "docDate", "number", "number",
			"createdAt", "createdAt");

	public record Filter(String kind, String status, Long depotId, String q) {
	}

	private final InventoryCountRepository counts;

	private final InventoryCountLineRepository lines;

	private final ProductCatalog catalog;

	private final ProductCostPrices costPrices;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final StockLedger ledger;

	private final DocumentNumbering numbering;

	private final AuditTrail audit;

	InventoryCountService(InventoryCountRepository counts, InventoryCountLineRepository lines, ProductCatalog catalog,
			ProductCostPrices costPrices, CompanyDirectory companies, StockLots lots, StockLedger ledger,
			DocumentNumbering numbering, AuditTrail audit) {
		this.audit = audit;
		this.counts = counts;
		this.lines = lines;
		this.catalog = catalog;
		this.costPrices = costPrices;
		this.companies = companies;
		this.lots = lots;
		this.ledger = ledger;
		this.numbering = numbering;
	}

	// ---------- read ----------

	@Transactional(readOnly = true)
	public PageResponse<InventoryCountDto.ListItem> list(Filter filter, Pageable pageable) {
		Specification<InventoryCount> spec = Specs.inCompany(CompanyScope.current().companyId());
		// only the counts of the user's depots (owner: all)
		var allowed = DepotAccess.restriction();
		if (allowed.isPresent()) {
			Set<Long> ids = allowed.get();
			spec = spec.and((root, query, cb) -> ids.isEmpty() ? cb.disjunction() : root.get("depotId").in(ids));
		}
		if (filter.kind() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("kind"), filter.kind()));
		}
		if (filter.status() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), filter.status()));
		}
		if (filter.depotId() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("depotId"), filter.depotId()));
		}
		if (filter.q() != null) {
			spec = spec.and((root, query, cb) -> Specs.containsIgnoreCase(cb, root.get("number"), filter.q()));
		}
		Page<InventoryCount> page = counts.findAll(spec, pageable);
		Map<Long, DepotInfo> depots = companies.depots(
				page.getContent().stream().map(InventoryCount::getDepotId).collect(Collectors.toSet()));
		return PageResponse.of(page, c -> new InventoryCountDto.ListItem(c.getId(), c.getKind(), c.getNumber(),
				c.getStatus(), c.getDocDate(), c.getDepotId(), depots.get(c.getDepotId()).code(), c.getCreatedAt()));
	}

	@Transactional(readOnly = true)
	public InventoryCountDto.Detail get(long id) {
		return detail(find(id));
	}

	// ---------- drafts ----------

	public InventoryCountDto.Detail create(InventoryCountDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		InventoryCount count = new InventoryCount(scope);
		apply(count, request);
		counts.saveAndFlush(count);
		saveLines(scope, count, request.lines());
		return detail(count);
	}

	/** PUT = the whole draft; locked, {@code request.version} must be the current one (409 STALE_VERSION). */
	public InventoryCountDto.Detail update(long id, InventoryCountDto.Request request) {
		InventoryCount count = counts.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(count.getDepotId());
		Versions.check(count.getVersion(), request.version());
		requireDraft(count);
		count.touch();
		if (count.isInitial()) {
			requireCostPermission();
		}
		apply(count, request);
		lines.deleteLines(count.getCompanyId(), count.getId());
		saveLines(CompanyScope.current(), count, request.lines());
		counts.flush();
		return detail(count);
	}

	public void delete(long id) {
		InventoryCount count = find(id);
		requireDraft(count);
		lines.deleteLines(count.getCompanyId(), count.getId());
		counts.delete(count);
	}

	private void apply(InventoryCount count, InventoryCountDto.Request request) {
		if (InventoryCount.INITIAL.equals(request.kind())) {
			requireCostPermission();
		}
		companies.requireActiveDepot(request.depotId(), "depotId");
		DepotAccess.requireUsable(request.depotId(), "depotId");
		count.change(request.kind(), request.docDate() == null ? AlgeriaTime.today() : request.docDate(),
				request.depotId(), request.notes());
	}

	private void saveLines(CompanyScope scope, InventoryCount count, List<InventoryCountDto.LineRequest> requests) {
		Set<String> seen = new HashSet<>();
		List<InventoryCountLine> result = new ArrayList<>();
		for (int i = 0; i < requests.size(); i++) {
			InventoryCountDto.LineRequest r = requests.get(i);
			String field = "lines[" + i + "].";
			ProductInfo product = catalog.requireActiveProduct(r.productId(), field + "productId");
			Long lotId = lots.resolve(product, r.lotNumber(), r.expiryDate(), field + "lotNumber");
			if (!seen.add(r.productId() + ":" + lotId)) {
				throw Errors.badRequest("DUPLICATE_LINE", "Ce produit (et ce lot) est déjà compté sur une autre ligne.",
						Map.of("field", field + "productId", "productId", r.productId()));
			}
			BigDecimal unitCost = null;
			if (count.isInitial()) {
				if (r.unitCost() == null) {
					throw Errors.validation(field + "unitCost", "obligatoire pour un stock initial");
				}
				unitCost = r.unitCost();
			}
			result.add(new InventoryCountLine(scope, count.getId(), i + 1, r.productId(), lotId, r.countedQty(),
					unitCost, r.reason()));
		}
		lines.saveAll(result);
	}

	// ---------- validate ----------

	public InventoryCountDto.Detail validate(long id) {
		InventoryCount count = counts.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(count.getDepotId());
		requireDraft(count);
		List<InventoryCountLine> countLines = lines.findByCompanyIdAndCountIdOrderByLineNoAsc(count.getCompanyId(),
				count.getId());
		if (countLines.isEmpty()) {
			throw Errors.emptyDocument();
		}
		companies.requireActiveDepot(count.getDepotId(), "depotId");
		String number = numbering.nextNumber(DocumentType.INVENTORY_COUNT, count.getDepotId(), count.getDocDate());

		List<StockMoveRequest> moves = new ArrayList<>();
		if (count.isInitial()) {
			for (InventoryCountLine line : countLines) {
				if (line.getCountedQty().signum() > 0) {
					moves.add(new StockMoveRequest(count.getDepotId(), line.getProductId(), line.getLotId(),
							MoveType.INITIAL_IN, line.getCountedQty(), line.getUnitCost(), MoveSource.INVENTORY_LINE,
							line.getId()));
				}
			}
		}
		else {
			// lock the products first, in id order (same order as the ledger), then read the system quantities
			Map<Long, BigDecimal> cmups = new HashMap<>();
			for (long productId : new TreeSet<>(countLines.stream().map(InventoryCountLine::getProductId).toList())) {
				cmups.put(productId, costPrices.lockAndGet(productId));
			}
			List<InventoryCountLine> ordered = countLines.stream()
				.sorted(Comparator.comparingLong(InventoryCountLine::getProductId)
					.thenComparing(InventoryCountLine::getLotId, Comparator.nullsFirst(Comparator.naturalOrder())))
				.toList();
			for (InventoryCountLine line : ordered) {
				BigDecimal expected = ledger.quantity(count.getDepotId(), line.getProductId(), line.getLotId());
				line.freeze(expected, cmups.get(line.getProductId()));
				BigDecimal difference = line.computedDifference();
				if (difference.signum() != 0) {
					moves.add(StockMoveRequest.atCmup(count.getDepotId(), line.getProductId(), line.getLotId(),
							difference.signum() > 0 ? MoveType.ADJUSTMENT_IN : MoveType.ADJUSTMENT_OUT,
							difference.abs(), MoveSource.INVENTORY_LINE, line.getId()));
				}
			}
		}
		ledger.record(moves);
		count.validate(number, CurrentUserContext.current().map(CurrentUser::userId).orElse(null));
		counts.flush();
		audit.record("inventory_count", count.getId(), "COUNT_VALIDATE", null, AuditTrail.values("number", number,
				"kind", count.getKind(), "docDate", count.getDocDate(), "depotId", count.getDepotId(), "lines",
				countLines.size(), "moves", moves.size()));
		BusinessLog.log("document_validated", "type", "INVENTORY_COUNT", "id", count.getId(), "number", number);
		return detail(count);
	}

	// ---------- helpers ----------

	/** The count, if it is this company's and in a depot the user may use; otherwise 404 NOT_FOUND. */
	private InventoryCount find(long id) {
		InventoryCount count = counts.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(count.getDepotId());
		return count;
	}

	private static void requireDraft(InventoryCount count) {
		if (!count.isDraft()) {
			throw Errors.notDraft(count.getStatus());
		}
	}

	private static void requireCostPermission() {
		if (!StockAccess.canSeeCost()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
					"Un stock initial contient des coûts : il faut la permission masterdata.cost.view.");
		}
	}

	private InventoryCountDto.Detail detail(InventoryCount c) {
		List<InventoryCountLine> countLines = lines.findByCompanyIdAndCountIdOrderByLineNoAsc(c.getCompanyId(),
				c.getId());
		Map<Long, ProductInfo> products = catalog.products(
				countLines.stream().map(InventoryCountLine::getProductId).collect(Collectors.toSet()));
		Map<Long, LotInfo> lotInfos = lots.lots(countLines.stream().map(InventoryCountLine::getLotId).toList());
		DepotInfo depot = companies.depots(Set.of(c.getDepotId())).get(c.getDepotId());
		boolean showCost = StockAccess.canSeeCost();
		List<InventoryCountDto.Line> out = countLines.stream().map(l -> {
			ProductInfo p = products.get(l.getProductId());
			LotInfo lot = l.getLotId() == null ? null : lotInfos.get(l.getLotId());
			return new InventoryCountDto.Line(l.getId(), l.getLineNo(), l.getProductId(), p.code(), p.nameFr(),
					p.baseUnitCode(), l.getLotId(), lot == null ? null : lot.lotNumber(),
					lot == null ? null : lot.expiryDate(), l.getExpectedQty(), l.getCountedQty(),
					l.computedDifference(), showCost ? l.getUnitCost() : null, l.getReason());
		}).toList();
		return new InventoryCountDto.Detail(c.getId(), c.getKind(), c.getNumber(), c.getStatus(), c.getDocDate(),
				c.getDepotId(), depot.code(), c.getNotes(), out, c.getValidatedAt(), c.getValidatedBy(),
				c.getCreatedAt(), c.getUpdatedAt(), c.getVersion());
	}

}
