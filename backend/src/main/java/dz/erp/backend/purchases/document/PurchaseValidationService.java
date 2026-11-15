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
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.DocumentNumbering;
import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.security.DepotAccess;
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

	PurchaseValidationService(PurchaseDocumentRepository documents, PurchaseDocumentLineRepository lines,
			PurchaseLandedCostRepository landedCosts, PurchaseInvoiceReceiptRepository invoiceReceipts,
			PurchaseRules rules, PurchaseReadService read, SupplierDirectory suppliers, CompanyDirectory companies,
			DocumentNumbering numbering, StockLedger ledger, ProductCatalog catalog) {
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
			requireStillValidated(lockSource(doc.getSourceDocumentId()));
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
		PurchaseCalculations.apply(doc, docLines,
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
		return read.detail(doc);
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
