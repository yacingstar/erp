package dz.erp.backend.stock.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.PackagingInfo;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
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
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.MoveType;
import dz.erp.backend.stock.StockLedger;
import dz.erp.backend.stock.StockLots;
import dz.erp.backend.stock.StockLots.LotInfo;
import dz.erp.backend.stock.StockMoveRequest;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transfers between two depots of the company (BLUEPRINT Group 5).
 * <ul>
 *   <li>drafts: create / update (PUT = whole draft, lines replaced) / delete;</li>
 *   <li>validate, in ONE transaction: number STOCK_TRANSFER (series of the source depot) + per line a TRANSFER_OUT
 *       at the source and a TRANSFER_IN at the target, both at the current CMUP (the CMUP does not change);
 *       INSUFFICIENT_STOCK at the source rolls everything back, number included;</li>
 *   <li>cancel (reason required): exact reversal of the moves; INSUFFICIENT_STOCK if the goods already left the
 *       target depot.</li>
 * </ul>
 */
@Service
@Transactional
public class StockTransferService {

	public static final Map<String, String> SORTABLE = Map.of("docDate", "docDate", "number", "number",
			"createdAt", "createdAt");

	public record Filter(String status, Long depotId, LocalDate from, LocalDate to, String q) {
	}

	private final StockTransferRepository transfers;

	private final StockTransferLineRepository lines;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final StockLedger ledger;

	private final DocumentNumbering numbering;

	private final AuditTrail audit;

	StockTransferService(StockTransferRepository transfers, StockTransferLineRepository lines, ProductCatalog catalog,
			CompanyDirectory companies, StockLots lots, StockLedger ledger, DocumentNumbering numbering, AuditTrail audit) {
		this.audit = audit;
		this.transfers = transfers;
		this.lines = lines;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
		this.ledger = ledger;
		this.numbering = numbering;
	}

	// ---------- read ----------

	@Transactional(readOnly = true)
	public PageResponse<StockTransferDto.ListItem> list(Filter filter, Pageable pageable) {
		Specification<StockTransfer> spec = Specs.inCompany(CompanyScope.current().companyId());
		// only the transfers whose two depots the user may use (owner: all)
		var allowed = DepotAccess.restriction();
		if (allowed.isPresent()) {
			Set<Long> ids = allowed.get();
			spec = spec.and((root, query, cb) -> ids.isEmpty() ? cb.disjunction()
					: cb.and(root.get("fromDepotId").in(ids), root.get("toDepotId").in(ids)));
		}
		if (filter.status() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), filter.status()));
		}
		if (filter.depotId() != null) {
			spec = spec.and((root, query, cb) -> cb.or(cb.equal(root.get("fromDepotId"), filter.depotId()),
					cb.equal(root.get("toDepotId"), filter.depotId())));
		}
		if (filter.from() != null) {
			spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("docDate"), filter.from()));
		}
		if (filter.to() != null) {
			spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("docDate"), filter.to()));
		}
		if (filter.q() != null) {
			spec = spec.and((root, query, cb) -> Specs.containsIgnoreCase(cb, root.get("number"), filter.q()));
		}
		Page<StockTransfer> page = transfers.findAll(spec, pageable);
		Map<Long, DepotInfo> depots = companies.depots(page.getContent().stream()
			.flatMap(t -> Stream.of(t.getFromDepotId(), t.getToDepotId())).collect(Collectors.toSet()));
		return PageResponse.of(page, t -> new StockTransferDto.ListItem(t.getId(), t.getNumber(), t.getStatus(),
				t.getDocDate(), t.getFromDepotId(), depots.get(t.getFromDepotId()).code(), t.getToDepotId(),
				depots.get(t.getToDepotId()).code(), t.getCreatedAt()));
	}

	@Transactional(readOnly = true)
	public StockTransferDto.Detail get(long id) {
		return detail(find(id));
	}

	// ---------- drafts ----------

	public StockTransferDto.Detail create(StockTransferDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		StockTransfer transfer = new StockTransfer(scope);
		apply(transfer, request);
		transfers.saveAndFlush(transfer);
		saveLines(scope, transfer.getId(), request.lines());
		return detail(transfer);
	}

	/** PUT = the whole draft; locked, {@code request.version} must be the current one (409 STALE_VERSION). */
	public StockTransferDto.Detail update(long id, StockTransferDto.Request request) {
		StockTransfer transfer = lock(id);
		Versions.check(transfer.getVersion(), request.version());
		requireDraft(transfer);
		transfer.touch();
		apply(transfer, request);
		lines.deleteLines(transfer.getCompanyId(), transfer.getId());
		saveLines(CompanyScope.current(), transfer.getId(), request.lines());
		transfers.flush();
		return detail(transfer);
	}

	public void delete(long id) {
		StockTransfer transfer = find(id);
		requireDraft(transfer);
		lines.deleteLines(transfer.getCompanyId(), transfer.getId());
		transfers.delete(transfer);
	}

	private void apply(StockTransfer transfer, StockTransferDto.Request request) {
		companies.requireActiveDepot(request.fromDepotId(), "fromDepotId");
		companies.requireActiveDepot(request.toDepotId(), "toDepotId");
		DepotAccess.requireUsable(request.fromDepotId(), "fromDepotId");
		DepotAccess.requireUsable(request.toDepotId(), "toDepotId");
		if (request.fromDepotId().equals(request.toDepotId())) {
			throw Errors.validation("toDepotId", "doit être différent du dépôt de départ");
		}
		transfer.change(request.docDate() == null ? AlgeriaTime.today() : request.docDate(), request.fromDepotId(),
				request.toDepotId(), request.notes());
	}

	/** Checks every line (product / packaging / lot of this company, active) and computes qty_base. */
	private void saveLines(CompanyScope scope, long transferId, List<StockTransferDto.LineRequest> requests) {
		List<StockTransferLine> result = new ArrayList<>();
		for (int i = 0; i < requests.size(); i++) {
			StockTransferDto.LineRequest r = requests.get(i);
			String field = "lines[" + i + "].";
			ProductInfo product = catalog.requireActiveProduct(r.productId(), field + "productId");
			BigDecimal perPackage = BigDecimal.ONE;
			if (r.packagingId() != null) {
				perPackage = catalog.requireActivePackaging(r.productId(), r.packagingId(), field + "packagingId")
					.qtyPerPackage();
			}
			BigDecimal qtyBase = r.quantity().multiply(perPackage).setScale(3, RoundingMode.HALF_UP);
			if (qtyBase.signum() <= 0) {
				throw Errors.validation(field + "quantity", "trop petite");
			}
			Long lotId = lots.requireLotOfProduct(product, r.lotId(), field + "lotId");
			result.add(new StockTransferLine(scope, transferId, i + 1, r.productId(), r.packagingId(), lotId,
					r.quantity(), qtyBase));
		}
		lines.saveAll(result);
	}

	// ---------- validate / cancel ----------

	/** Number + moves, in the caller's single transaction: all or nothing. */
	public StockTransferDto.Detail validate(long id) {
		StockTransfer transfer = lock(id);
		requireDraft(transfer);
		List<StockTransferLine> transferLines = lines.findByCompanyIdAndTransferIdOrderByLineNoAsc(
				transfer.getCompanyId(), transfer.getId());
		if (transferLines.isEmpty()) {
			throw Errors.emptyDocument();
		}
		companies.requireActiveDepot(transfer.getFromDepotId(), "fromDepotId");
		companies.requireActiveDepot(transfer.getToDepotId(), "toDepotId");

		String number = numbering.nextNumber(DocumentType.STOCK_TRANSFER, transfer.getFromDepotId(),
				transfer.getDocDate());
		List<StockMoveRequest> moves = new ArrayList<>();
		for (StockTransferLine line : transferLines) {
			moves.add(StockMoveRequest.atCmup(transfer.getFromDepotId(), line.getProductId(), line.getLotId(),
					MoveType.TRANSFER_OUT, line.getQtyBase(), MoveSource.TRANSFER_LINE, line.getId()));
			moves.add(StockMoveRequest.atCmup(transfer.getToDepotId(), line.getProductId(), line.getLotId(),
					MoveType.TRANSFER_IN, line.getQtyBase(), MoveSource.TRANSFER_LINE, line.getId()));
		}
		ledger.record(moves);
		transfer.validate(number, currentUserId());
		transfers.flush();
		audit.record("stock_transfer", transfer.getId(), "TRANSFER_VALIDATE", null, AuditTrail.values("number", number,
				"docDate", transfer.getDocDate(), "fromDepotId", transfer.getFromDepotId(), "toDepotId",
				transfer.getToDepotId(), "lines", transferLines.size(), "status", transfer.getStatus()));
		BusinessLog.log("document_validated", "type", "STOCK_TRANSFER", "id", transfer.getId(), "number", number);
		return detail(transfer);
	}

	public StockTransferDto.Detail cancel(long id, String reason) {
		StockTransfer transfer = lock(id);
		if (!StockTransfer.VALIDATED.equals(transfer.getStatus())) {
			throw Errors.notValidated(transfer.getStatus());
		}
		List<Long> lineIds = lines.findByCompanyIdAndTransferIdOrderByLineNoAsc(transfer.getCompanyId(),
				transfer.getId()).stream().map(StockTransferLine::getId).toList();
		ledger.reverse(MoveSource.TRANSFER_LINE, lineIds);
		transfer.cancel(reason, currentUserId());
		transfers.flush();
		audit.record("stock_transfer", transfer.getId(), "TRANSFER_CANCEL", AuditTrail.values("status", "VALIDATED"),
				AuditTrail.values("number", transfer.getNumber(), "status", transfer.getStatus(), "cancelReason", reason));
		BusinessLog.log("document_cancelled", "type", "STOCK_TRANSFER", "id", transfer.getId(), "number",
				transfer.getNumber());
		return detail(transfer);
	}

	// ---------- helpers ----------

	/** The transfer, if it is this company's and the user may use BOTH its depots; otherwise 404 NOT_FOUND. */
	private StockTransfer find(long id) {
		return readable(transfers.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound));
	}

	private StockTransfer lock(long id) {
		return readable(transfers.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound));
	}

	private static StockTransfer readable(StockTransfer transfer) {
		DepotAccess.requireReadable(transfer.getFromDepotId(), transfer.getToDepotId());
		return transfer;
	}

	private static void requireDraft(StockTransfer transfer) {
		if (!transfer.isDraft()) {
			throw Errors.notDraft(transfer.getStatus());
		}
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

	private StockTransferDto.Detail detail(StockTransfer t) {
		List<StockTransferLine> transferLines = lines.findByCompanyIdAndTransferIdOrderByLineNoAsc(t.getCompanyId(),
				t.getId());
		Map<Long, ProductInfo> products = catalog.products(
				transferLines.stream().map(StockTransferLine::getProductId).collect(Collectors.toSet()));
		Map<Long, LotInfo> lotInfos = lots.lots(transferLines.stream().map(StockTransferLine::getLotId).toList());
		Map<Long, DepotInfo> depots = companies.depots(Set.of(t.getFromDepotId(), t.getToDepotId()));
		List<StockTransferDto.Line> out = transferLines.stream().map(l -> {
			ProductInfo p = products.get(l.getProductId());
			PackagingInfo pack = l.getPackagingId() == null ? null
					: catalog.packaging(l.getProductId(), l.getPackagingId()).orElse(null);
			LotInfo lot = l.getLotId() == null ? null : lotInfos.get(l.getLotId());
			return new StockTransferDto.Line(l.getId(), l.getLineNo(), l.getProductId(), p.code(), p.nameFr(),
					l.getPackagingId(), pack == null ? null : pack.name(), l.getLotId(),
					lot == null ? null : lot.lotNumber(), lot == null ? null : lot.expiryDate(), l.getQuantity(),
					l.getQtyBase(), p.baseUnitCode());
		}).toList();
		return new StockTransferDto.Detail(t.getId(), t.getNumber(), t.getStatus(), t.getDocDate(),
				t.getFromDepotId(), depots.get(t.getFromDepotId()).code(), t.getToDepotId(),
				depots.get(t.getToDepotId()).code(), t.getNotes(), out, t.getValidatedAt(), t.getValidatedBy(),
				t.getCancelledAt(), t.getCancelledBy(), t.getCancelReason(), t.getCreatedAt(), t.getUpdatedAt(),
				t.getVersion());
	}

}
