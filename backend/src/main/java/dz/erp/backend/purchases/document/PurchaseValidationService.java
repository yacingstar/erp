package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.masterdata.SupplierDirectory.SupplierInfo;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.DocumentNumbering;
import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.totals.DocumentTotals;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.MoveType;
import dz.erp.backend.stock.RecordedMove;
import dz.erp.backend.stock.StockLedger;
import dz.erp.backend.stock.StockMoveRequest;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validation and cancellation of purchase documents. Each public method is ONE database transaction: the legal
 * number, the supplier / tax regime snapshot, the totals, the unit costs, the stock moves and the CMUP are all
 * committed together, or (at the first error) nothing at all - not even the number, which stays free for the next
 * document (gapless numbering).
 * <p>
 * Locks, so two users can't break a rule at the same moment: the document itself, and its source documents (the
 * order of a reception, the receptions of an invoice, the invoice of a credit note) are read with
 * {@code SELECT ... FOR UPDATE}; the series row (numbering) and the product rows (CMUP) are locked further down.
 */
@Service
@Transactional
public class PurchaseValidationService {

	private static final Map<String, DocumentType> NUMBERING = Map.of(PurchaseDocument.ORDER,
			DocumentType.PURCHASE_ORDER, PurchaseDocument.RECEIPT, DocumentType.PURCHASE_RECEIPT,
			PurchaseDocument.INVOICE, DocumentType.PURCHASE_INVOICE, PurchaseDocument.CREDIT_NOTE,
			DocumentType.PURCHASE_CREDIT_NOTE);

	private final PurchaseDocumentRepository documents;

	private final PurchaseDocumentLineRepository lines;

	private final PurchaseLandedCostRepository landedCosts;

	private final PurchaseInvoiceReceiptRepository invoiceReceipts;

	private final PurchaseRules rules;

	private final PurchaseReadService read;

	private final SupplierDirectory suppliers;

	private final CompanyDirectory companies;

	private final DocumentNumbering numbering;

	private final StockLedger ledger;

	private final ProductCatalog catalog;

	private final PurchaseTaxes taxes;

	private final AuditTrail audit;

	private final PurchaseQuantities quantities;

	PurchaseValidationService(PurchaseDocumentRepository documents, PurchaseDocumentLineRepository lines,
			PurchaseLandedCostRepository landedCosts, PurchaseInvoiceReceiptRepository invoiceReceipts,
			PurchaseRules rules, PurchaseReadService read, SupplierDirectory suppliers, CompanyDirectory companies,
			DocumentNumbering numbering, StockLedger ledger, ProductCatalog catalog, PurchaseQuantities quantities,
			PurchaseTaxes taxes, AuditTrail audit) {
		this.quantities = quantities;
		this.documents = documents;
		this.lines = lines;
		this.landedCosts = landedCosts;
		this.invoiceReceipts = invoiceReceipts;
		this.rules = rules;
		this.read = read;
		this.suppliers = suppliers;
		this.companies = companies;
		this.numbering = numbering;
		this.ledger = ledger;
		this.catalog = catalog;
		this.taxes = taxes;
		this.audit = audit;
	}

	public PurchaseDto.Detail validate(long id) {
		PurchaseDocument doc = lock(id);
		PurchaseAccess.requireValidate(doc.getDocType());
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		long companyId = doc.getCompanyId();
		List<PurchaseDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, doc.getId());
		if (docLines.isEmpty()) {
			throw Errors.emptyDocument();
		}
		companies.requireActiveDepot(doc.getDepotId(), "depotId");
		SupplierInfo supplier = suppliers.supplier(doc.getSupplierId())
			.orElseThrow(() -> Errors.invalidReference("supplierId", doc.getSupplierId()));

		// ---------- the supplier's bill ----------
		if (doc.is(PurchaseDocument.INVOICE) || doc.is(PurchaseDocument.CREDIT_NOTE)) {
			if (doc.getSupplierInvoiceNumber() == null) {
				throw Errors.validation("supplierInvoiceNumber", "obligatoire pour valider");
			}
			if (doc.getSupplierInvoiceDate() == null) {
				throw Errors.validation("supplierInvoiceDate", "obligatoire pour valider");
			}
			rules.checkSupplierInvoiceUnique(doc);
		}

		// ---------- source documents: still validated, locked; quantities still available ----------
		if (doc.getSourceDocumentId() != null) {
			PurchaseDocument source = lockSource(doc.getSourceDocumentId());
			requireStillValidated(source);
			PurchaseRules.requireOrderOpen(source);
		}
		if (doc.is(PurchaseDocument.INVOICE)) {
			for (PurchaseInvoiceReceipt link : invoiceReceipts.findByCompanyIdAndInvoiceIdOrderByReceiptIdAsc(companyId,
					doc.getId())) {
				requireStillValidated(lockSource(link.getReceiptId()));
			}
		}
		rules.checkSourceQuantities(doc, docLines);

		// ---------- snapshot, totals, number ----------
		doc.snapshot(supplier, companies.currentTaxRegime());
		// the product's current Arabic name on the typed lines (copied lines keep their source line's snapshot)
		List<PurchaseDocumentLine> typed = docLines.stream().filter(l -> l.getSourceLineId() == null).toList();
		if (!typed.isEmpty()) {
			Map<Long, ProductInfo> products = catalog
				.products(typed.stream().map(PurchaseDocumentLine::getProductId).toList());
			typed.forEach(l -> l.descriptionAr(products.get(l.getProductId()).nameAr()));
		}
		DocumentTotals.Result totals = PurchaseCalculations.apply(doc, docLines,
				landedCosts.findByCompanyIdAndDocumentIdOrderByIdAsc(companyId, doc.getId()));
		String number = numbering.nextNumber(NUMBERING.get(doc.getDocType()), doc.getDepotId(), doc.getDocDate());

		// ---------- stock and CMUP ----------
		if (doc.isMovesStock()) {
			List<StockMoveRequest> moves = new ArrayList<>();
			boolean returning = doc.is(PurchaseDocument.CREDIT_NOTE);
			List<BigDecimal> costs = returning ? List.of()
					: PurchaseCalculations.unitCosts(docLines, doc.getGlobalDiscountAmount(), doc.getCompanyTaxRegime());
			for (int i = 0; i < docLines.size(); i++) {
				PurchaseDocumentLine line = docLines.get(i);
				if (returning) {
					moves.add(StockMoveRequest.atCmup(doc.getDepotId(), line.getProductId(), line.getLotId(),
							MoveType.PURCHASE_RETURN_OUT, line.getQtyBase(), MoveSource.PURCHASE_LINE, line.getId()));
				}
				else {
					line.unitCost(costs.get(i));
					moves.add(new StockMoveRequest(doc.getDepotId(), line.getProductId(), line.getLotId(),
							MoveType.PURCHASE_IN, line.getQtyBase(), line.getUnitCost(), MoveSource.PURCHASE_LINE,
							line.getId()));
				}
			}
			List<RecordedMove> recorded = ledger.record(moves);
			if (returning) {
				// a return leaves at the CMUP of that moment: keep it on the line (like the cost of a sale)
				Map<Long, PurchaseDocumentLine> byId = docLines.stream()
					.collect(Collectors.toMap(PurchaseDocumentLine::getId, Function.identity()));
				recorded.forEach(m -> byId.get(m.sourceLineId()).unitCost(m.unitCost()));
			}
		}

		doc.validate(number, currentUserId());
		documents.flush();
		// the TVA breakdown is stored once, from the same result as the totals (V21)
		taxes.store(doc, totals.taxes());
		audit.record("purchase_document", doc.getId(), "PURCHASE_VALIDATE", null, auditValues(doc));
		BusinessLog.log("document_validated", "type", doc.getDocType(), "id", doc.getId(), "number", number);
		return read.detail(doc);
	}

	/**
	 * ORDER partly received: closes the remaining quantity (« Soldée », V22) with a reason. What was received stays;
	 * no reception can use the order afterwards (ORDER_CLOSED, also for a draft reception at its validation). An order
	 * with nothing received is cancelled instead (ORDER_NOT_PARTLY_RECEIVED); a fully received one has nothing left.
	 */
	public PurchaseDto.Detail close(long id, String reason) {
		PurchaseDocument doc = lock(id);
		if (!doc.is(PurchaseDocument.ORDER)) {
			throw Errors.conflict("NOT_AN_ORDER", "Seule une commande peut être soldée.", Map.of("docType", doc.getDocType()));
		}
		if (!doc.isValidated()) {
			throw Errors.notValidated(doc.getStatus());
		}
		if (doc.isClosed()) {
			throw Errors.conflict("ORDER_CLOSED", "Cette commande est déjà soldée.", Map.of("id", doc.getId()));
		}
		String status = quantities.receptionStatus(List.of(doc.getId())).get(doc.getId());
		if (!PurchaseQuantities.PARTIALLY_RECEIVED.equals(status)) {
			throw Errors.conflict("ORDER_NOT_PARTLY_RECEIVED", PurchaseQuantities.FULLY_RECEIVED.equals(status)
					? "Cette commande est entièrement reçue : il ne reste rien à solder."
					: "Rien n'a encore été reçu : annulez la commande au lieu de la solder.",
					Map.of("receptionStatus", String.valueOf(status)));
		}
		doc.close(reason, currentUserId());
		documents.flush();
		audit.record("purchase_document", doc.getId(), "PURCHASE_ORDER_CLOSE", AuditTrail.values("closed", false),
				AuditTrail.values("number", doc.getNumber(), "closed", true, "closeReason", reason));
		return read.detail(doc);
	}

	/** What the audit row of a validation / cancellation keeps: number and totals. */
	private static java.util.Map<String, Object> auditValues(PurchaseDocument doc) {
		return AuditTrail.values("docType", doc.getDocType(), "number", doc.getNumber(), "docDate", doc.getDocDate(),
				"supplierId", doc.getSupplierId(), "supplierName", doc.getSupplierName(),
				"supplierInvoiceNumber", doc.getSupplierInvoiceNumber(), "totalHt", doc.getTotalHt(),
				"totalTva", doc.getTotalTva(), "stampDuty", doc.getStampDuty(), "totalTtc", doc.getTotalTtc(),
				"status", doc.getStatus());
	}

	/**
	 * Only ORDER and RECEIPT can be cancelled (an invoice is corrected by a credit note). An order with validated
	 * receptions can't (ORDER_HAS_RECEIPTS); a reception on an invoice (even a draft one) can't
	 * (RECEIPT_INVOICED); otherwise the reception's moves are reversed (INSUFFICIENT_STOCK if the goods already left)
	 * and the CMUP loses their effect.
	 */
	public PurchaseDto.Detail cancel(long id, String reason) {
		PurchaseDocument doc = lock(id);
		if (!doc.is(PurchaseDocument.ORDER) && !doc.is(PurchaseDocument.RECEIPT)) {
			throw Errors.conflict("NOT_CANCELLABLE",
					"Une facture ou un avoir ne s'annule pas : faites un avoir.", Map.of("docType", doc.getDocType()));
		}
		if (!doc.isValidated()) {
			throw Errors.notValidated(doc.getStatus());
		}
		long companyId = doc.getCompanyId();
		if (doc.is(PurchaseDocument.ORDER)) {
			if (documents.existsByCompanyIdAndSourceDocumentIdAndDocTypeAndStatus(companyId, doc.getId(),
					PurchaseDocument.RECEIPT, PurchaseDocument.VALIDATED)) {
				throw Errors.conflict("ORDER_HAS_RECEIPTS",
						"Cette commande a déjà des réceptions validées : elle ne peut plus être annulée.");
			}
		}
		else {
			List<PurchaseInvoiceReceipt> links = invoiceReceipts.findByCompanyIdAndReceiptIdIn(companyId,
					List.of(doc.getId()));
			if (!links.isEmpty()) {
				throw Errors.conflict("RECEIPT_INVOICED", "Cette réception est sur une facture : elle ne peut pas être annulée.",
						Map.of("invoiceId", links.getFirst().getInvoiceId()));
			}
			List<Long> lineIds = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, doc.getId()).stream()
				.map(PurchaseDocumentLine::getId).toList();
			ledger.reverse(MoveSource.PURCHASE_LINE, lineIds);
		}
		doc.cancel(reason, currentUserId());
		documents.flush();
		java.util.Map<String, Object> after = auditValues(doc);
		after.put("cancelReason", reason);
		audit.record("purchase_document", doc.getId(), "PURCHASE_CANCEL",
				AuditTrail.values("status", PurchaseDocument.VALIDATED), after);
		BusinessLog.log("document_cancelled", "type", doc.getDocType(), "id", doc.getId(), "number", doc.getNumber());
		return read.detail(doc);
	}

	/** The document to validate / cancel, locked; 404 NOT_FOUND if it is in a depot the user may not use. */
	private PurchaseDocument lock(long id) {
		PurchaseDocument doc = lockSource(id);
		DepotAccess.requireReadable(doc.getDepotId());
		return doc;
	}

	/** A source document (order, receptions, invoice), locked. Its depot was checked when the draft was saved. */
	private PurchaseDocument lockSource(long id) {
		return documents.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
	}

	private static void requireStillValidated(PurchaseDocument source) {
		if (!source.isValidated()) {
			throw Errors.conflict("SOURCE_NOT_VALIDATED", "Le document d'origine n'est plus validé.",
					Map.of("id", source.getId(), "status", source.getStatus()));
		}
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

}
