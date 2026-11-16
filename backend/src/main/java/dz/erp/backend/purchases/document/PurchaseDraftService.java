package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.PackagingInfo;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.masterdata.SupplierDirectory.SupplierInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.stock.StockLots;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Drafts of purchase documents (BLUEPRINT Group 4): create, update (PUT = the whole draft, lines replaced), delete
 * (drafts only), landed costs. Every save re-checks the references, takes the supplier / tax regime snapshot again
 * and recomputes the totals with the shared calculator.
 * <p>
 * What each type accepts:
 * <ul>
 *   <li>ORDER: free lines, no lot, never moves stock;</li>
 *   <li>RECEIPT: moves stock; free lines, or lines of ONE validated order of the same supplier
 *       ({@code sourceDocumentId} + {@code sourceLineId}, at most the remaining quantity); lots for tracked
 *       products; landed costs;</li>
 *   <li>INVOICE: from validated receptions of the same supplier not invoiced yet ({@code receiptIds}: lines
 *       copied, no stock), or direct (free lines, moves stock like a reception, landed costs); supplier invoice
 *       number unique per supplier; stamp duty typed from the bill;</li>
 *   <li>CREDIT_NOTE: corrects one validated invoice ({@code sourceDocumentId}); {@code returnsGoods} = lines of
 *       that invoice sent back (stock out, at most invoiced - already returned), otherwise a price correction
 *       (free lines, no stock).</li>
 * </ul>
 */
@Service
@Transactional
public class PurchaseDraftService {

	private final PurchaseDocumentRepository documents;

	private final PurchaseDocumentLineRepository lines;

	private final PurchaseLandedCostRepository landedCosts;

	private final PurchaseInvoiceReceiptRepository invoiceReceipts;

	private final PurchaseRules rules;

	private final PurchaseReadService read;

	private final SupplierDirectory suppliers;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	PurchaseDraftService(PurchaseDocumentRepository documents, PurchaseDocumentLineRepository lines,
			PurchaseLandedCostRepository landedCosts, PurchaseInvoiceReceiptRepository invoiceReceipts,
			PurchaseRules rules, PurchaseReadService read, SupplierDirectory suppliers, ProductCatalog catalog,
			CompanyDirectory companies, StockLots lots) {
		this.documents = documents;
		this.lines = lines;
		this.landedCosts = landedCosts;
		this.invoiceReceipts = invoiceReceipts;
		this.rules = rules;
		this.read = read;
		this.suppliers = suppliers;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
	}

	// ---------- drafts ----------

	public PurchaseDto.Detail create(PurchaseDto.Request request) {
		PurchaseAccess.requireEdit(request.docType());
		CompanyScope scope = CompanyScope.current();
		PurchaseDocument doc = new PurchaseDocument(scope, request.docType());
		PurchaseDocument source = applyHeader(doc, request);
		rules.checkSupplierInvoiceUnique(doc);
		documents.saveAndFlush(doc);
		saveLines(scope, doc, source, request);
		return recompute(doc);
	}

	/**
	 * PUT = the whole draft. The row is locked and {@code request.version} must be the current one (optimistic
	 * locking, 409 STALE_VERSION).
	 */
	public PurchaseDto.Detail update(long id, PurchaseDto.Request request) {
		PurchaseDocument doc = documents.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(doc.getDepotId());
		Versions.check(doc.getVersion(), request.version());
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		PurchaseAccess.requireEdit(doc.getDocType());
		doc.touch();
		if (!doc.getDocType().equals(request.docType())) {
			throw Errors.validation("docType", "ne peut pas changer");
		}
		PurchaseDocument source = applyHeader(doc, request);
		rules.checkSupplierInvoiceUnique(doc);
		lines.deleteLines(doc.getCompanyId(), doc.getId());
		invoiceReceipts.deleteAllOf(doc.getCompanyId(), doc.getId());
		saveLines(CompanyScope.current(), doc, source, request);
		if (!doc.allowsLandedCosts()
				&& !landedCosts.findByCompanyIdAndDocumentIdOrderByIdAsc(doc.getCompanyId(), doc.getId()).isEmpty()) {
			throw landedCostsNotAllowed();
		}
		return recompute(doc);
	}

	public void delete(long id) {
		PurchaseDocument doc = findDraft(id);
		PurchaseAccess.requireEdit(doc.getDocType());
		landedCosts.deleteAllOf(doc.getCompanyId(), doc.getId());
		invoiceReceipts.deleteAllOf(doc.getCompanyId(), doc.getId());
		lines.deleteLines(doc.getCompanyId(), doc.getId());
		documents.delete(doc);
	}

	/**
	 * Header fields + the rules of the document type. Returns the source document (order of a reception, invoice of
	 * a credit note) or null.
	 */
	private PurchaseDocument applyHeader(PurchaseDocument doc, PurchaseDto.Request r) {
		String type = doc.getDocType();
		SupplierInfo supplier = suppliers.requireActiveSupplier(r.supplierId(), "supplierId");
		companies.requireActiveDepot(r.depotId(), "depotId");
		DepotAccess.requireUsable(r.depotId(), "depotId");
		boolean billing = type.equals(PurchaseDocument.INVOICE) || type.equals(PurchaseDocument.CREDIT_NOTE);
		if (!billing && (r.supplierInvoiceNumber() != null || r.supplierInvoiceDate() != null)) {
			throw Errors.validation("supplierInvoiceNumber", "seulement sur une facture ou un avoir");
		}
		if (!type.equals(PurchaseDocument.INVOICE) && r.stampDuty() != null && r.stampDuty().signum() != 0) {
			throw Errors.validation("stampDuty", "seulement sur une facture");
		}
		if (!type.equals(PurchaseDocument.INVOICE) && !r.receiptIds().isEmpty()) {
			throw Errors.validation("receiptIds", "seulement sur une facture");
		}
		if (!type.equals(PurchaseDocument.CREDIT_NOTE) && r.returnsGoods() != null) {
			throw Errors.validation("returnsGoods", "seulement sur un avoir");
		}

		PurchaseDocument source = null;
		switch (type) {
			case PurchaseDocument.RECEIPT -> {
				if (r.sourceDocumentId() != null) {
					source = requireSource(r.sourceDocumentId(), PurchaseDocument.ORDER, supplier.id(), "sourceDocumentId");
				}
			}
			case PurchaseDocument.CREDIT_NOTE -> {
				if (r.sourceDocumentId() == null) {
					throw Errors.validation("sourceDocumentId", "obligatoire : la facture corrigée");
				}
				source = requireSource(r.sourceDocumentId(), PurchaseDocument.INVOICE, supplier.id(), "sourceDocumentId");
			}
			default -> {
				if (r.sourceDocumentId() != null) {
					throw Errors.validation("sourceDocumentId", "non autorisé pour ce type de document");
				}
			}
		}
		boolean movesStock = switch (type) {
			case PurchaseDocument.RECEIPT -> true;
			case PurchaseDocument.INVOICE -> r.receiptIds().isEmpty();
			case PurchaseDocument.CREDIT_NOTE -> Boolean.TRUE.equals(r.returnsGoods());
			default -> false;
		};
		LocalDate docDate = r.docDate() == null ? AlgeriaTime.today() : r.docDate();
		// no due date typed: the supplier's payment terms (0 days = due on the document date)
		LocalDate dueDate = r.dueDate() != null ? r.dueDate() : docDate.plusDays(supplier.paymentTermsDays());
		doc.change(docDate, dueDate, r.depotId(),
				r.paymentMethod(), r.supplierInvoiceNumber(), r.supplierInvoiceDate(),
				r.globalDiscountPct() == null ? BigDecimal.ZERO : r.globalDiscountPct(),
				type.equals(PurchaseDocument.INVOICE) && r.stampDuty() != null ? r.stampDuty() : BigDecimal.ZERO,
				source == null ? null : source.getId(), movesStock, r.notes());
		doc.snapshot(supplier, companies.currentTaxRegime());
		return source;
	}

	/**
	 * A validated document of the expected type, of the same supplier, in a depot the user may use (otherwise the
	 * user can't even see it: INVALID_REFERENCE).
	 */
	private PurchaseDocument requireSource(long id, String type, long supplierId, String field) {
		PurchaseDocument source = documents.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.filter(d -> d.is(type) && d.getSupplierId() == supplierId && DepotAccess.canUse(d.getDepotId()))
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!source.isValidated()) {
			throw Errors.conflict("SOURCE_NOT_VALIDATED", "Le document d'origine doit être validé (et non annulé).",
					Map.of("field", field, "id", id, "status", source.getStatus()));
		}
		PurchaseRules.requireOrderOpen(source);
		return source;
	}

	private void saveLines(CompanyScope scope, PurchaseDocument doc, PurchaseDocument source,
			PurchaseDto.Request r) {
		List<PurchaseDocumentLine> result = new ArrayList<>();
		if (doc.is(PurchaseDocument.INVOICE) && !r.receiptIds().isEmpty()) {
			if (!r.lines().isEmpty()) {
				throw Errors.validation("lines", "une facture de réceptions reprend leurs lignes : n'en envoyez pas");
			}
			copyReceiptLines(scope, doc, r.receiptIds(), result);
		}
		else {
			for (int i = 0; i < r.lines().size(); i++) {
				result.add(line(scope, doc, source, r.lines().get(i), i));
			}
		}
		lines.saveAll(result);
		rules.checkSourceQuantities(doc, result);
	}

	/** Invoice from receptions: link each one (a reception is billed once) and copy its lines. */
	private void copyReceiptLines(CompanyScope scope, PurchaseDocument invoice, List<Long> receiptIds,
			List<PurchaseDocumentLine> out) {
		for (PurchaseInvoiceReceipt link : invoiceReceipts.findByCompanyIdAndReceiptIdIn(scope.companyId(), receiptIds)) {
			if (link.getInvoiceId() != invoice.getId()) {
				throw Errors.conflict("RECEIPT_ALREADY_INVOICED", "Cette réception est déjà sur une autre facture.",
						Map.of("receiptId", link.getReceiptId(), "invoiceId", link.getInvoiceId()));
			}
		}
		int lineNo = 0;
		for (int i = 0; i < receiptIds.size(); i++) {
			PurchaseDocument receipt = requireSource(receiptIds.get(i), PurchaseDocument.RECEIPT,
					invoice.getSupplierId(), "receiptIds[" + i + "]");
			invoiceReceipts.save(new PurchaseInvoiceReceipt(scope, invoice.getId(), receipt.getId()));
			for (PurchaseDocumentLine l : lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(scope.companyId(),
					receipt.getId())) {
				out.add(new PurchaseDocumentLine(scope, invoice.getId(), ++lineNo, l.getProductId(), l.getPackagingId(),
						l.getLotId(), l.getDescription(), l.getQuantity(), l.getQtyBase(), l.getUnitPriceHt(),
						l.getDiscountPct(), l.getTaxRateId(), l.getTaxRatePct(), l.getId())
					.descriptionAr(l.getDescriptionAr()));
			}
		}
	}

	/** One typed line: free, or copied from a line of the source document. */
	private PurchaseDocumentLine line(CompanyScope scope, PurchaseDocument doc, PurchaseDocument source,
			PurchaseDto.LineRequest r, int index) {
		String field = "lines[" + index + "].";
		boolean returning = doc.is(PurchaseDocument.CREDIT_NOTE) && doc.isMovesStock();
		PurchaseDocumentLine from = null;
		if (r.sourceLineId() != null) {
			if (source == null) {
				throw Errors.validation(field + "sourceLineId", "seulement pour une réception de commande ou un avoir");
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

		BigDecimal unitPrice = r.unitPriceHt() != null ? r.unitPriceHt() : from == null ? null : from.getUnitPriceHt();
		if (unitPrice == null) {
			throw Errors.validation(field + "unitPriceHt", "obligatoire");
		}
		BigDecimal discount = r.discountPct() != null ? r.discountPct()
				: from == null ? BigDecimal.ZERO : from.getDiscountPct();
		BigDecimal qtyBase = r.quantity().multiply(perPackage).setScale(3, RoundingMode.HALF_UP);
		if (qtyBase.signum() <= 0) {
			throw Errors.validation(field + "quantity", "trop petite");
		}

		Long lotId = null;
		if (returning) {
			if (r.lotNumber() != null || r.expiryDate() != null) {
				throw Errors.validation(field + "lotNumber", "le lot est celui de la ligne de facture");
			}
			lotId = Objects.requireNonNull(from).getLotId();
		}
		else if (doc.isMovesStock()) {
			lotId = lots.resolve(product, r.lotNumber(), r.expiryDate(), field + "lotNumber");
		}
		else if (r.lotNumber() != null || r.expiryDate() != null) {
			throw Errors.validation(field + "lotNumber", "seulement sur un document qui fait entrer du stock");
		}
		return new PurchaseDocumentLine(scope, doc.getId(), index + 1, product.id(), packagingId, lotId, description,
				r.quantity(), qtyBase, unitPrice, discount, taxRateId, taxRatePct, from == null ? null : from.getId())
			.descriptionAr(descriptionAr);
	}

	// ---------- landed costs ----------

	@Transactional(readOnly = true)
	public List<PurchaseDto.LandedCost> landedCosts(long documentId) {
		PurchaseDocument doc = find(documentId);
		return landedCosts.findByCompanyIdAndDocumentIdOrderByIdAsc(doc.getCompanyId(), doc.getId()).stream()
			.map(c -> new PurchaseDto.LandedCost(c.getId(), c.getDescription(), c.getAmountHt(), c.getSupplierId(),
					c.getAllocationMethod()))
			.toList();
	}

	public PurchaseDto.Detail addLandedCost(long documentId, PurchaseDto.LandedCostRequest request) {
		PurchaseDocument doc = findDraft(documentId);
		doc.touch();
		if (!doc.allowsLandedCosts()) {
			throw landedCostsNotAllowed();
		}
		PurchaseLandedCost cost = new PurchaseLandedCost(CompanyScope.current(), doc.getId());
		applyCost(cost, request);
		landedCosts.save(cost);
		return recompute(doc);
	}

	public PurchaseDto.Detail updateLandedCost(long documentId, long costId, PurchaseDto.LandedCostRequest request) {
		PurchaseDocument doc = findDraft(documentId);
		doc.touch();
		applyCost(findCost(doc, costId), request);
		return recompute(doc);
	}

	public PurchaseDto.Detail deleteLandedCost(long documentId, long costId) {
		PurchaseDocument doc = findDraft(documentId);
		doc.touch();
		landedCosts.delete(findCost(doc, costId));
		landedCosts.flush();
		return recompute(doc);
	}

	private void applyCost(PurchaseLandedCost cost, PurchaseDto.LandedCostRequest r) {
		if (r.supplierId() != null) {
			suppliers.requireActiveSupplier(r.supplierId(), "supplierId");
		}
		cost.change(r.description(), r.amountHt(), r.supplierId(), r.allocationMethod());
	}

	private PurchaseLandedCost findCost(PurchaseDocument doc, long costId) {
		return landedCosts.findByIdAndCompanyId(costId, doc.getCompanyId())
			.filter(c -> c.getDocumentId() == doc.getId())
			.orElseThrow(Errors::notFound);
	}

	private static RuntimeException landedCostsNotAllowed() {
		return Errors.conflict("LANDED_COSTS_NOT_ALLOWED",
				"Les frais d'approche ne sont possibles que sur une réception ou une facture directe.");
	}

	// ---------- helpers ----------

	/** Totals + landed cost shares from the stored lines, then the full answer. */
	private PurchaseDto.Detail recompute(PurchaseDocument doc) {
		List<PurchaseDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(doc.getCompanyId(),
				doc.getId());
		PurchaseCalculations.apply(doc, docLines,
				landedCosts.findByCompanyIdAndDocumentIdOrderByIdAsc(doc.getCompanyId(), doc.getId()));
		documents.flush();
		return read.detail(doc);
	}

	/** The document, if it is this company's and in a depot the user may use; otherwise 404 NOT_FOUND. */
	private PurchaseDocument find(long id) {
		PurchaseDocument doc = documents.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(doc.getDepotId());
		return doc;
	}

	private PurchaseDocument findDraft(long id) {
		PurchaseDocument doc = find(id);
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		return doc;
	}

}
