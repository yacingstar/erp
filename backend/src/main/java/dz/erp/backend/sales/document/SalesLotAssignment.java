package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.PackagingInfo;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.stock.StockAvailability;
import dz.erp.backend.stock.StockAvailability.FefoPlan;
import dz.erp.backend.stock.StockAvailability.LotStock;
import dz.erp.backend.stock.StockAvailability.LotTake;
import dz.erp.backend.stock.StockLots;
import dz.erp.backend.stock.StockLots.LotInfo;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Automatic lot choice at validation (FEFO: first expired, first out) for the lines of a delivery / direct invoice
 * whose product is tracked by lot or expiry and that have no lot yet.
 * <ul>
 *   <li>the lots of the depot with stock, earliest expiry first; expired lots are never taken;</li>
 *   <li>lines that already have a lot (typed by the user) are served first: their quantities are taken off those
 *       lots before the automatic choice;</li>
 *   <li>a line that one lot can't cover alone is SPLIT into one line per lot. The split lines keep the packaging
 *       when the quantity of each part is a whole number of packages (3 decimals); otherwise the part is written in
 *       the base unit, at price per package / qty per package (4 decimals) — a cent of difference on the line total
 *       is possible in that case;</li>
 *   <li>not enough non-expired stock: 409 INSUFFICIENT_STOCK (same code as the stock module) with the line, what
 *       was asked and what is available.</li>
 * </ul>
 * Lines are renumbered when a split happens (the draft's lines are replaced: they have no stock moves yet).
 * <p>
 * Then {@link #requireNotExpired}: no line may take goods out of an EXPIRED lot, whether the lot was typed by the
 * user or chosen here (409 EXPIRED_LOT).
 */
@Component
class SalesLotAssignment {

	private final ProductCatalog catalog;

	private final StockAvailability availability;

	private final CompanyDirectory companies;

	private final SalesDocumentLineRepository lines;

	private final StockLots lots;

	SalesLotAssignment(ProductCatalog catalog, StockAvailability availability, CompanyDirectory companies,
			SalesDocumentLineRepository lines, StockLots lots) {
		this.catalog = catalog;
		this.availability = availability;
		this.companies = companies;
		this.lines = lines;
		this.lots = lots;
	}

	/**
	 * Goods never leave from an expired lot (expiry date before today, Algiers): 409 EXPIRED_LOT, details
	 * {@code {field, lineNo, productId, productCode, lotId, lotNumber, expiryDate}} for the first such line.
	 */
	void requireNotExpired(List<SalesDocumentLine> docLines) {
		Map<Long, LotInfo> lotInfos = lots.lots(docLines.stream().map(SalesDocumentLine::getLotId).toList());
		LocalDate today = AlgeriaTime.today();
		for (int i = 0; i < docLines.size(); i++) {
			SalesDocumentLine line = docLines.get(i);
			LotInfo lot = line.getLotId() == null ? null : lotInfos.get(line.getLotId());
			if (lot == null || lot.expiryDate() == null || !lot.expiryDate().isBefore(today)) {
				continue;
			}
			ProductInfo product = catalog.product(line.getProductId()).orElseThrow();
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("field", "lines[" + i + "].lotId");
			details.put("lineNo", line.getLineNo());
			details.put("productId", product.id());
			details.put("productCode", product.code());
			details.put("lotId", lot.id());
			details.put("lotNumber", lot.lotNumber());
			details.put("expiryDate", lot.expiryDate().toString());
			throw new ApiException(HttpStatus.CONFLICT, "EXPIRED_LOT",
					"Le lot " + lot.lotNumber() + " de " + product.code() + " est périmé (" + lot.expiryDate()
							+ ") : il ne peut pas sortir.", details);
		}
	}

	/** A part of a line: the lot and the base quantity taken from it. */
	private record Part(long lotId, BigDecimal qtyBase) {
	}

	/** @return the document's lines after the choice (the same list, or the new lines after a split) */
	List<SalesDocumentLine> assign(SalesDocument doc, List<SalesDocumentLine> docLines) {
		Map<Long, ProductInfo> products = catalog.products(docLines.stream().map(SalesDocumentLine::getProductId).toList());
		List<SalesDocumentLine> todo = docLines.stream()
			.filter(l -> l.getLotId() == null && products.get(l.getProductId()).needsLot())
			.toList();
		if (todo.isEmpty()) {
			return docLines;
		}

		// what each lot of the products to serve still has (FEFO order), minus the lines with a typed lot
		Map<Long, List<LotStock>> stock = new HashMap<>();
		for (long productId : todo.stream().map(SalesDocumentLine::getProductId).distinct().toList()) {
			stock.put(productId, new ArrayList<>(availability.lotsInStock(productId, doc.getDepotId())));
		}
		for (SalesDocumentLine line : docLines) {
			if (line.getLotId() != null && stock.containsKey(line.getProductId())) {
				take(stock.get(line.getProductId()), line.getLotId(), line.getQtyBase());
			}
		}

		Map<SalesDocumentLine, List<Part>> plans = new LinkedHashMap<>();
		boolean split = false;
		for (SalesDocumentLine line : todo) {
			List<LotStock> lots = stock.get(line.getProductId());
			FefoPlan plan = StockAvailability.plan(lots, line.getQtyBase());
			if (plan.shortfall().signum() > 0) {
				throw insufficient(doc, docLines.indexOf(line), line, products.get(line.getProductId()), plan);
			}
			List<Part> parts = new ArrayList<>();
			for (LotTake t : plan.takes()) {
				parts.add(new Part(t.lotId(), t.quantity()));
				take(lots, t.lotId(), t.quantity());
			}
			plans.put(line, parts);
			split |= parts.size() > 1;
		}

		if (!split) {
			plans.forEach((line, parts) -> line.lot(parts.getFirst().lotId()));
			return docLines;
		}

		// at least one split: rebuild the lines (numbered again), the draft's old lines are removed first
		CompanyScope scope = CompanyScope.current();
		List<SalesDocumentLine> rebuilt = new ArrayList<>();
		for (SalesDocumentLine line : docLines) {
			List<Part> parts = plans.get(line);
			if (parts == null) {
				rebuilt.add(line.copy(scope, rebuilt.size() + 1, line.getLotId(), line.getPackagingId(),
						line.getQuantity(), line.getQtyBase(), line.getUnitPriceHt()));
				continue;
			}
			BigDecimal perPackage = line.getPackagingId() == null ? BigDecimal.ONE
					: catalog.packaging(line.getProductId(), line.getPackagingId()).map(PackagingInfo::qtyPerPackage)
						.orElseThrow();
			for (Part part : parts) {
				rebuilt.add(partLine(scope, line, rebuilt.size() + 1, part, perPackage, parts.size() == 1));
			}
		}
		lines.deleteLines(doc.getCompanyId(), doc.getId());
		return lines.saveAll(rebuilt);
	}

	private static SalesDocumentLine partLine(CompanyScope scope, SalesDocumentLine line, int lineNo, Part part,
			BigDecimal perPackage, boolean whole) {
		if (whole) {
			return line.copy(scope, lineNo, part.lotId(), line.getPackagingId(), line.getQuantity(), line.getQtyBase(),
					line.getUnitPriceHt());
		}
		if (line.getPackagingId() == null) {
			return line.copy(scope, lineNo, part.lotId(), null, part.qtyBase(), part.qtyBase(), line.getUnitPriceHt());
		}
		BigDecimal packages = part.qtyBase().divide(perPackage, 3, RoundingMode.HALF_UP);
		if (packages.multiply(perPackage).compareTo(part.qtyBase()) == 0) {
			return line.copy(scope, lineNo, part.lotId(), line.getPackagingId(), packages, part.qtyBase(),
					line.getUnitPriceHt());
		}
		BigDecimal basePrice = line.getUnitPriceHt().divide(perPackage, 4, RoundingMode.HALF_UP);
		return line.copy(scope, lineNo, part.lotId(), null, part.qtyBase(), part.qtyBase(), basePrice);
	}

	/** Takes {@code qty} off a lot of the list (an unknown lot = not in stock here: nothing to take off). */
	private static void take(List<LotStock> lots, long lotId, BigDecimal qty) {
		for (int i = 0; i < lots.size(); i++) {
			LotStock lot = lots.get(i);
			if (lot.lotId() == lotId) {
				lots.set(i, new LotStock(lot.lotId(), lot.lotNumber(), lot.expiryDate(), lot.quantity().subtract(qty),
						lot.expired()));
				return;
			}
		}
	}

	private ApiException insufficient(SalesDocument doc, int index, SalesDocumentLine line, ProductInfo product,
			FefoPlan plan) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("field", "lines[" + index + "].lotId");
		details.put("lineNo", line.getLineNo());
		details.put("productId", product.id());
		details.put("productCode", product.code());
		details.put("depotId", doc.getDepotId());
		String depotCode = companies.depots(Set.of(doc.getDepotId())).get(doc.getDepotId()).code();
		details.put("depotCode", depotCode);
		details.put("requestedQuantity", line.getQtyBase());
		details.put("availableQuantity", plan.covered());
		details.put("expiredQuantity", plan.expiredQuantity());
		return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
				"Stock insuffisant (lots non périmés) pour " + product.code() + " au dépôt " + depotCode + ".", details);
	}

}
