package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.PackagingInfo;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.sales.stampduty.StampDutyRules;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.stock.StockLots;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drafts of sales documents (BLUEPRINT Group 3): create, update (PUT = the whole draft, lines replaced), delete
 * (drafts only), and "convert" a validated proforma into a delivery / direct invoice draft. Every save re-checks the
 * references, takes the customer snapshot again, applies the price control and recomputes the totals with the shared
 * calculator.
 * <p>
 * What each type accepts:
 * <ul>
 *   <li>PROFORMA: free lines, no lot, never moves stock;</li>
 *   <li>DELIVERY: moves stock; free lines, or lines of ONE validated proforma of the same customer
 *       ({@code sourceDocumentId} + {@code sourceLineId}); optional lot per line (else FEFO at validation);</li>
 *   <li>INVOICE: from validated deliveries of the same customer not invoiced yet ({@code deliveryIds}: lines copied
 *       with their lot and cost, no stock), or direct (like a delivery, moves stock); payment method (CASH = stamp
 *       duty);</li>
 *   <li>CREDIT_NOTE: corrects one validated invoice ({@code sourceDocumentId}); {@code returnsGoods} = lines of that
 *       invoice coming back (stock in, at most invoiced - already returned), otherwise financial only (no stock,
 *       TTC at most the invoice TTC - its validated credit notes). No depot given = the invoice's depot.</li>
 * </ul>
 * A proforma gives at most one delivery / direct invoice ({@link SalesConversions}).
 * Unit price HT left empty = the customer's price level price (lookup rules of report 13), or the source line's.
 */
@Service
@Transactional
public class SalesDraftService {

	private final SalesDocumentRepository documents;

	private final SalesDocumentLineRepository lines;

	private final SalesInvoiceDeliveryRepository links;

	private final SalesQuantities quantities;

	private final SalesPricing pricing;

	private final SalesConversions conversions;

	private final SalesReadService read;

	private final CustomerDirectory customers;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final StampDutyRules stampDuty;

	SalesDraftService(SalesDocumentRepository documents, SalesDocumentLineRepository lines,
			SalesInvoiceDeliveryRepository links, SalesQuantities quantities, SalesPricing pricing,
			SalesConversions conversions, SalesReadService read, CustomerDirectory customers, ProductCatalog catalog,
			CompanyDirectory companies, StockLots lots, StampDutyRules stampDuty) {
		this.documents = documents;
		this.lines = lines;
		this.links = links;
		this.quantities = quantities;
		this.pricing = pricing;
		this.conversions = conversions;
		this.read = read;
		this.customers = customers;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
		this.stampDuty = stampDuty;
	}

	// ---------- drafts ----------

	public SalesDto.Detail create(SalesDto.Request request) {
		SalesAccess.requireEdit(request.docType());
		return read.detail(createDraft(request, false));
	}

	/** A new draft, without the permission check of {@link #create} (the counter sale has its own permission). */
	SalesDocument createDraft(SalesDto.Request request, boolean counterSale) {
		CompanyScope scope = CompanyScope.current();
		SalesDocument doc = new SalesDocument(scope, request.docType(), counterSale);
		SalesDocument source = applyHeader(doc, request);
		documents.saveAndFlush(doc);
		saveLines(scope, doc, source, request);
		recompute(doc, source);
		return doc;
	}

	/**
	 * PUT = the whole draft. The row is locked and {@code request.version} must be the current one (optimistic
	 * locking, 409 STALE_VERSION: someone else saved, validated or deleted it since the screen was loaded).
	 */
	public SalesDto.Detail update(long id, SalesDto.Request request) {
		SalesDocument doc = documents.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(doc.getDepotId());
		Versions.check(doc.getVersion(), request.version());
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		SalesAccess.requireEdit(doc.getDocType());
		doc.touch();
		if (!doc.getDocType().equals(request.docType())) {
			throw Errors.validation("docType", "ne peut pas changer");
		}
		SalesDocument source = applyHeader(doc, request);
		lines.deleteLines(doc.getCompanyId(), doc.getId());
		links.deleteAllOf(doc.getCompanyId(), doc.getId());
		saveLines(CompanyScope.current(), doc, source, request);
		recompute(doc, source);
		return read.detail(doc);
	}

	public void delete(long id) {
		SalesDocument doc = findDraft(id);
		SalesAccess.requireEdit(doc.getDocType());
		links.deleteAllOf(doc.getCompanyId(), doc.getId());
		lines.deleteLines(doc.getCompanyId(), doc.getId());
		documents.delete(doc);
	}

	/**
	 * A validated proforma → a new DELIVERY or direct INVOICE draft: same customer, global discount and lines
	 * (quantity, price, discount; {@code sourceLineId} = the proforma line), linked by {@code sourceDocumentId}.
	 * Only once (PROFORMA_ALREADY_CONVERTED, unless every document made from it is cancelled). The proforma's line
	 * prices and discounts are honoured even for a user without sales.price_override ({@link SalesPricing}).
	 */
	public SalesDto.Detail convert(long proformaId, SalesDto.ConvertRequest request) {
		SalesDocument proforma = read.find(proformaId);
		SalesAccess.requireEdit(request.targetType());
		if (!proforma.is(SalesDocument.PROFORMA)) {
			throw Errors.conflict("NOT_A_PROFORMA", "Seule une proforma peut être transformée.",
					Map.of("docType", proforma.getDocType()));
		}
		if (!proforma.isValidated()) {
			throw Errors.conflict("SOURCE_NOT_VALIDATED", "La proforma doit être validée (et non annulée).",
					Map.of("id", proforma.getId(), "status", proforma.getStatus()));
		}
		List<SalesDto.LineRequest> copied = lines
			.findByCompanyIdAndDocumentIdOrderByLineNoAsc(proforma.getCompanyId(), proforma.getId()).stream()
			.map(l -> new SalesDto.LineRequest(null, null, null, l.getQuantity(), null, null, l.getId()))
			.toList();
		boolean invoice = SalesDocument.INVOICE.equals(request.targetType());
		SalesDto.Request draft = new SalesDto.Request(request.targetType(), proforma.getCustomerId(),
				request.depotId() == null ? proforma.getDepotId() : request.depotId(), request.docDate(), null,
				proforma.getGlobalDiscountPct(), invoice ? proforma.getPaymentMethod() : null, proforma.getId(),
				List.of(), null, proforma.getNotes(), copied, null);
		return create(draft);
	}

	/** Header fields + the rules of the document type. Returns the source document (proforma / invoice) or null. */
	private SalesDocument applyHeader(SalesDocument doc, SalesDto.Request r) {
		String type = doc.getDocType();
		CustomerInfo customer = customers.requireActiveCustomer(r.customerId(), "customerId");
		boolean fromDeliveries = type.equals(SalesDocument.INVOICE) && !r.deliveryIds().isEmpty();
		if (!type.equals(SalesDocument.INVOICE) && !r.deliveryIds().isEmpty()) {
			throw Errors.validation("deliveryIds", "seulement sur une facture");
		}
		if (!type.equals(SalesDocument.CREDIT_NOTE) && r.returnsGoods() != null) {
			throw Errors.validation("returnsGoods", "seulement sur un avoir");
		}

		SalesDocument source = null;
		switch (type) {
			case SalesDocument.DELIVERY, SalesDocument.INVOICE -> {
				if (r.sourceDocumentId() != null) {
					if (fromDeliveries) {
						throw Errors.validation("sourceDocumentId", "une facture de BL n'a pas de proforma");
					}
					source = requireSource(r.sourceDocumentId(), SalesDocument.PROFORMA, customer.id(),
							"sourceDocumentId");
					conversions.requireNotConverted(source, doc.getId(), false);
				}
			}
			case SalesDocument.CREDIT_NOTE -> {
				if (r.sourceDocumentId() == null) {
					throw Errors.validation("sourceDocumentId", "obligatoire : la facture corrigée");
				}
				source = requireSource(r.sourceDocumentId(), SalesDocument.INVOICE, customer.id(), "sourceDocumentId");
			}
			default -> {
				if (r.sourceDocumentId() != null) {
					throw Errors.validation("sourceDocumentId", "non autorisé pour ce type de document");
				}
			}
		}
		// no depot given: a credit note takes the invoice's depot (goods come back where they left); else required
		Long depotId = r.depotId();
		if (depotId == null) {
			if (source == null || !type.equals(SalesDocument.CREDIT_NOTE)) {
				throw Errors.validation("depotId", "obligatoire");
			}
			depotId = source.getDepotId();
		}
		companies.requireActiveDepot(depotId, "depotId");
		DepotAccess.requireUsable(depotId, "depotId");
		boolean movesStock = switch (type) {
			case SalesDocument.DELIVERY -> true;
			case SalesDocument.INVOICE -> !fromDeliveries;
			case SalesDocument.CREDIT_NOTE -> Boolean.TRUE.equals(r.returnsGoods());
			default -> false;
		};
		LocalDate docDate = r.docDate() == null ? AlgeriaTime.today() : r.docDate();
		// no due date typed: the customer's payment terms (0 days = due on the document date)
		LocalDate dueDate = r.dueDate() != null ? r.dueDate() : docDate.plusDays(customer.paymentTermsDays());
		BigDecimal global = r.globalDiscountPct();
		if (global == null) {
			// a credit note follows the invoice it corrects; an invoice from deliveries is set when they are read
			global = source != null && type.equals(SalesDocument.CREDIT_NOTE) ? source.getGlobalDiscountPct()
					: BigDecimal.ZERO;
		}
		doc.change(docDate, dueDate, depotId, r.paymentMethod(), global, source == null ? null : source.getId(),
				movesStock, r.notes());
		doc.snapshot(customer);
		return source;
	}

	/**
	 * A validated document of the expected type, of the same customer, in a depot the user may use (otherwise the
	 * user can't even see it: INVALID_REFERENCE).
	 */
	private SalesDocument requireSource(long id, String type, long customerId, String field) {
		SalesDocument source = documents.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.filter(d -> d.is(type) && d.getCustomerId() == customerId && DepotAccess.canUse(d.getDepotId()))
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!source.isValidated()) {
			throw Errors.conflict("SOURCE_NOT_VALIDATED", "Le document d'origine doit être validé (et non annulé).",
					Map.of("field", field, "id", id, "status", source.getStatus()));
		}
		return source;
	}

	private void saveLines(CompanyScope scope, SalesDocument doc, SalesDocument source, SalesDto.Request r) {
		List<SalesDocumentLine> result = new ArrayList<>();
		if (doc.is(SalesDocument.INVOICE) && !r.deliveryIds().isEmpty()) {
			if (!r.lines().isEmpty()) {
				throw Errors.validation("lines", "une facture de BL reprend leurs lignes : n'en envoyez pas");
			}
			copyDeliveryLines(scope, doc, r, result);
		}
		else {
			for (int i = 0; i < r.lines().size(); i++) {
				result.add(line(scope, doc, source, r.lines().get(i), i));
			}
		}
		lines.saveAll(result);
		quantities.checkReturns(doc, result);
		pricing.checkGlobal(doc);
	}

	/** Invoice from deliveries: link each one (a delivery is billed once) and copy its lines (lot and cost kept). */
	private void copyDeliveryLines(CompanyScope scope, SalesDocument invoice, SalesDto.Request r,
			List<SalesDocumentLine> out) {
		List<Long> deliveryIds = r.deliveryIds();
		for (SalesInvoiceDelivery link : links.findByCompanyIdAndDeliveryIdIn(scope.companyId(), deliveryIds)) {
			if (link.getInvoiceId() != invoice.getId()) {
				throw Errors.conflict("DELIVERY_ALREADY_INVOICED", "Ce bon de livraison est déjà sur une autre facture.",
						Map.of("deliveryId", link.getDeliveryId(), "invoiceId", link.getInvoiceId()));
			}
		}
		Set<BigDecimal> globals = new TreeSet<>();
		int lineNo = 0;
		for (int i = 0; i < deliveryIds.size(); i++) {
			SalesDocument delivery = requireSource(deliveryIds.get(i), SalesDocument.DELIVERY, invoice.getCustomerId(),
					"deliveryIds[" + i + "]");
			globals.add(delivery.getGlobalDiscountPct().setScale(2, RoundingMode.UNNECESSARY));
			links.save(new SalesInvoiceDelivery(scope, invoice.getId(), delivery.getId()));
			for (SalesDocumentLine l : lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(scope.companyId(),
					delivery.getId())) {
				out.add(new SalesDocumentLine(scope, invoice.getId(), ++lineNo, l.getProductId(), l.getPackagingId(),
						l.getLotId(), l.getDescription(), l.getQuantity(), l.getQtyBase(), l.getUnitPriceHt(),
						l.getDiscountPct(), l.getTaxRateId(), l.getTaxRatePct(), l.getUnitCost(), l.getId())
					.descriptionAr(l.getDescriptionAr()));
			}
		}
		if (r.globalDiscountPct() == null) {
			// the invoice takes the deliveries' global discount; if they differ, the user must choose one
			if (globals.size() > 1) {
				throw Errors.conflict("DELIVERIES_DIFFERENT_DISCOUNTS",
						"Les bons de livraison ont des remises globales différentes : indiquez celle de la facture.",
						Map.of("field", "globalDiscountPct", "values", List.copyOf(globals)));
			}
			invoice.globalDiscountPct(globals.iterator().next());
		}
	}

	/** One typed line: free, or copied from a line of the source document (proforma line, invoice line). */
	private SalesDocumentLine line(CompanyScope scope, SalesDocument doc, SalesDocument source,
			SalesDto.LineRequest r, int index) {
		String field = "lines[" + index + "].";
		boolean returning = doc.is(SalesDocument.CREDIT_NOTE) && doc.isMovesStock();
		SalesDocumentLine from = null;
		if (r.sourceLineId() != null) {
			if (source == null) {
				throw Errors.validation(field + "sourceLineId", "seulement pour un document issu d'une proforma ou un avoir");
			}
			from = lines.findByIdAndCompanyId(r.sourceLineId(), doc.getCompanyId())
				.filter(l -> l.getDocumentId() == source.getId())
				.orElseThrow(() -> Errors.invalidReference(field + "sourceLineId", r.sourceLineId()));
			if (r.productId() != null && r.productId() != from.getProductId()) {
				throw Errors.validation(field + "productId", "doit être le produit de la ligne d'origine");
			}
			if (r.packagingId() != null && !r.packagingId().equals(from.getPackagingId())) {
				throw Errors.validation(field + "packagingId", "doit être le conditionnement de la ligne d'origine");
			}
		}
		else if (returning) {
			throw Errors.validation(field + "sourceLineId", "obligatoire : la ligne de facture retournée");
		}

		ProductInfo product;
		Long packagingId;
		BigDecimal perPackage = BigDecimal.ONE;
		String description;
		String descriptionAr;
		long taxRateId;
		BigDecimal taxRatePct;
		if (from != null) {
			product = catalog.product(from.getProductId()).orElseThrow();
			packagingId = from.getPackagingId();
			if (packagingId != null) {
				perPackage = catalog.packaging(product.id(), packagingId).map(PackagingInfo::qtyPerPackage).orElseThrow();
			}
			description = from.getDescription();
			descriptionAr = from.getDescriptionAr();
			taxRateId = from.getTaxRateId();
			taxRatePct = from.getTaxRatePct();
		}
		else {
			if (r.productId() == null) {
				throw Errors.validation(field + "productId", "obligatoire");
			}
			product = catalog.requireActiveProduct(r.productId(), field + "productId");
			packagingId = r.packagingId();
			if (packagingId != null) {
				perPackage = catalog.requireActivePackaging(product.id(), packagingId, field + "packagingId")
					.qtyPerPackage();
			}
			description = product.nameFr();
			descriptionAr = product.nameAr();
			taxRateId = product.taxRateId();
			taxRatePct = product.taxRatePct();
		}

		// price: typed, else the source line's, else the customer's price level
		boolean controlled = SalesPricing.linesControlled(doc);
		BigDecimal levelPrice = controlled ? pricing.levelPrice(doc, product.id(), packagingId).orElse(null) : null;
		BigDecimal unitPrice = r.unitPriceHt() != null ? r.unitPriceHt()
				: from != null ? from.getUnitPriceHt() : levelPrice;
		if (unitPrice == null) {
			throw SalesPricing.priceNotDefined(field + "unitPriceHt", product, packagingId, doc.getPriceLevelId());
		}
		BigDecimal discount = r.discountPct() != null ? r.discountPct()
				: from == null ? BigDecimal.ZERO : from.getDiscountPct();
		if (controlled) {
			// from != null here = a line of the validated proforma (its price and discount may be kept)
			pricing.checkLine(field, product, packagingId, doc.getPriceLevelId(), levelPrice, unitPrice, discount, from);
		}
		else if (returning && !SalesAccess.canOverridePrice()
				&& (unitPrice.compareTo(from.getUnitPriceHt()) != 0 || discount.compareTo(from.getDiscountPct()) != 0)) {
			// goods come back at the price they were sold at
			throw SalesPricing.priceChangeNotAllowed(field + "unitPriceHt", product.id(), product.code(),
					from.getUnitPriceHt(), unitPrice);
		}

		BigDecimal qtyBase = r.quantity().multiply(perPackage).setScale(3, RoundingMode.HALF_UP);
		if (qtyBase.signum() <= 0) {
			throw Errors.validation(field + "quantity", "trop petite");
		}

		Long lotId = null;
		BigDecimal unitCost = null;
		if (returning) {
			if (r.lotId() != null && !r.lotId().equals(from.getLotId())) {
				throw Errors.validation(field + "lotId", "le lot est celui de la ligne de facture");
			}
			lotId = from.getLotId();
			unitCost = from.getUnitCost();            // goods come back at the cost they left with
		}
		else if (doc.isMovesStock()) {
			if (r.lotId() != null) {
				lotId = lots.requireLotOfProduct(product, r.lotId(), field + "lotId");
			}
			// tracked product without lot: chosen FEFO at validation
		}
		else if (r.lotId() != null) {
			throw Errors.validation(field + "lotId", "seulement sur un document qui fait sortir du stock");
		}
		return new SalesDocumentLine(scope, doc.getId(), index + 1, product.id(), packagingId, lotId, description,
				r.quantity(), qtyBase, unitPrice, discount, taxRateId, taxRatePct, unitCost,
				from == null ? null : from.getId())
			.descriptionAr(descriptionAr);
	}

	// ---------- helpers ----------

	/** Totals from the stored lines; a financial credit note must stay within what is left of its invoice. */
	private void recompute(SalesDocument doc, SalesDocument source) {
		List<SalesDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(doc.getCompanyId(),
				doc.getId());
		SalesCalculations.apply(doc, docLines, "IFU".equals(companies.currentTaxRegime()),
				doc.isCashInvoice() ? stampDuty.bracketsFor(doc.getDocDate()) : List.of());
		if (doc.is(SalesDocument.CREDIT_NOTE)) {
			quantities.checkCreditAmount(doc, source);
		}
		documents.flush();
	}

	private SalesDocument findDraft(long id) {
		SalesDocument doc = read.find(id);
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		return doc;
	}

}
