package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.DocumentNumbering;
import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.sales.stampduty.StampDutyRules;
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
 * Validation and cancellation of sales documents. Each public method is ONE database transaction: the legal number,
 * the customer snapshot, the totals, the price / below-cost / credit checks, the lots and the stock moves are all
 * committed together, or (at the first error) nothing at all - not even the number, which stays free for the next
 * document (gapless numbering).
 * <p>
 * Order of a validation: source documents still validated (locked; a proforma not converted yet) → payment method →
 * customer + company tax regime snapshot → price control (validating user) → FEFO lots → no expired lot → totals
 * (+ stamp duty) → below cost → credit limit → credit note amount → number → stock moves.
 * <p>
 * Locks, so two users can't break a rule at the same moment: the document itself and its sources (proforma,
 * deliveries of an invoice, invoice of a credit note) are read with SELECT ... FOR UPDATE; the credit check takes a
 * per-customer lock; the series row (numbering) and the product rows (CMUP of returns) are locked further down.
 */
@Service
@Transactional
public class SalesValidationService {

	private static final Map<String, DocumentType> NUMBERING = Map.of(SalesDocument.PROFORMA,
			DocumentType.SALES_PROFORMA, SalesDocument.DELIVERY, DocumentType.SALES_DELIVERY, SalesDocument.INVOICE,
			DocumentType.SALES_INVOICE, SalesDocument.CREDIT_NOTE, DocumentType.SALES_CREDIT_NOTE);

	private final SalesDocumentRepository documents;

	private final SalesDocumentLineRepository lines;

	private final SalesInvoiceDeliveryRepository links;

	private final SalesQuantities quantities;

	private final SalesPricing pricing;

	private final SalesLotAssignment lotAssignment;

	private final SalesBelowCost belowCost;

	private final SalesCreditCheck credit;

	private final SalesConversions conversions;

	private final SalesReadService read;

	private final CustomerDirectory customers;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StampDutyRules stampDuty;

	private final DocumentNumbering numbering;

	private final StockLedger ledger;

	private final SalesTaxes taxes;

	private final AuditTrail audit;

	SalesValidationService(SalesDocumentRepository documents, SalesDocumentLineRepository lines,
			SalesInvoiceDeliveryRepository links, SalesQuantities quantities, SalesPricing pricing,
			SalesLotAssignment lotAssignment, SalesBelowCost belowCost, SalesCreditCheck credit,
			SalesConversions conversions, SalesReadService read, CustomerDirectory customers, ProductCatalog catalog,
			CompanyDirectory companies, StampDutyRules stampDuty, DocumentNumbering numbering, StockLedger ledger,
			SalesTaxes taxes, AuditTrail audit) {
		this.documents = documents;
		this.lines = lines;
		this.links = links;
		this.quantities = quantities;
		this.pricing = pricing;
		this.lotAssignment = lotAssignment;
		this.belowCost = belowCost;
		this.credit = credit;
		this.conversions = conversions;
		this.read = read;
		this.customers = customers;
		this.catalog = catalog;
		this.companies = companies;
		this.stampDuty = stampDuty;
		this.numbering = numbering;
		this.ledger = ledger;
		this.taxes = taxes;
		this.audit = audit;
	}

	public SalesDto.Detail validate(long id, boolean acceptBelowCost, boolean acceptCreditLimitOverride) {
		SalesDocument doc = lock(id);
		SalesAccess.requireValidate(doc.getDocType());
		validateLocked(doc, acceptBelowCost, acceptCreditLimitOverride);
		return read.detail(doc);
	}

	/** Validates a draft already locked (or just created, for the counter sale), in the caller's transaction. */
	void validateLocked(SalesDocument doc, boolean acceptBelowCost, boolean acceptCreditLimitOverride) {
		if (!doc.isDraft()) {
			throw Errors.notDraft(doc.getStatus());
		}
		long companyId = doc.getCompanyId();
		List<SalesDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, doc.getId());
		if (docLines.isEmpty()) {
			throw Errors.emptyDocument();
		}
		companies.requireActiveDepot(doc.getDepotId(), "depotId");
		CustomerInfo customer = customers.customer(doc.getCustomerId())
			.orElseThrow(() -> Errors.invalidReference("customerId", doc.getCustomerId()));

		// ---------- source documents: still validated, locked; quantities still available ----------
		SalesDocument source = null;
		if (doc.getSourceDocumentId() != null) {
			source = lockSource(doc.getSourceDocumentId());
			requireStillValidated(source);
			if (source.is(SalesDocument.PROFORMA)) {
				conversions.requireNotConverted(source, doc.getId(), true);
			}
		}
		if (doc.is(SalesDocument.INVOICE)) {
			for (SalesInvoiceDelivery link : links.findByCompanyIdAndInvoiceIdOrderByDeliveryIdAsc(companyId,
					doc.getId())) {
				requireStillValidated(lockSource(link.getDeliveryId()));
			}
			if (doc.getPaymentMethod() == null) {
				throw Errors.validation("paymentMethod", "obligatoire pour valider une facture");
			}
		}
		quantities.checkReturns(doc, docLines);

		// ---------- snapshots, price control (by the validating user), lots, totals ----------
		doc.snapshot(customer);
		doc.companyTaxRegime(companies.currentTaxRegime());
		snapshotArabicNames(docLines);
		pricing.checkDocument(doc, docLines);
		if (doc.isMovesStock() && !doc.is(SalesDocument.CREDIT_NOTE)) {
			docLines = lotAssignment.assign(doc, docLines);
			lotAssignment.requireNotExpired(docLines);
		}
		DocumentTotals.Result totals = SalesCalculations.apply(doc, docLines, "IFU".equals(doc.getCompanyTaxRegime()),
				doc.isCashInvoice() ? stampDuty.bracketsFor(doc.getDocDate()) : List.of());

		// ---------- business checks on the final amounts ----------
		belowCost.check(doc, docLines, acceptBelowCost);
		credit.check(doc, acceptCreditLimitOverride);
		if (doc.is(SalesDocument.CREDIT_NOTE)) {
			quantities.checkCreditAmount(doc, source);
		}

		// ---------- number, then stock ----------
		String number = numbering.nextNumber(NUMBERING.get(doc.getDocType()), doc.getDepotId(), doc.getDocDate());
		if (doc.isMovesStock()) {
			moveStock(doc, docLines);
		}
		doc.validate(number, currentUserId());
		documents.flush();
		// the TVA breakdown is stored once, from the same result as the totals (V21): PDFs, journals, TVA summary
		taxes.store(doc, totals.taxes());
		audit.record("sales_document", doc.getId(), "SALES_VALIDATE", null, auditValues(doc));
		BusinessLog.log("document_validated", "type", doc.getDocType(), "id", doc.getId(), "number", number);
	}

	/** What the audit row of a validation / cancellation keeps: number and totals (no secret). */
	private static java.util.Map<String, Object> auditValues(SalesDocument doc) {
		return AuditTrail.values("docType", doc.getDocType(), "number", doc.getNumber(), "docDate", doc.getDocDate(),
				"customerId", doc.getCustomerId(), "customerName", doc.getCustomerName(), "totalHt", doc.getTotalHt(),
				"totalTva", doc.getTotalTva(), "stampDuty", doc.getStampDuty(), "totalTtc", doc.getTotalTtc(),
				"status", doc.getStatus());
	}

	/**
	 * The product's CURRENT Arabic name on every line typed on this document (snapshot of the validation, like the
	 * customer). A line copied from another document's line (proforma, delivery, invoice) keeps that line's snapshot,
	 * as it keeps its French description.
	 */
	private void snapshotArabicNames(List<SalesDocumentLine> docLines) {
		List<SalesDocumentLine> typed = docLines.stream().filter(l -> l.getSourceLineId() == null).toList();
		if (typed.isEmpty()) {
			return;
		}
		Map<Long, ProductInfo> products = catalog.products(typed.stream().map(SalesDocumentLine::getProductId).toList());
		typed.forEach(l -> l.descriptionAr(products.get(l.getProductId()).nameAr()));
	}

	/**
	 * DELIVERY / direct INVOICE: SALE_OUT at the current CMUP, kept on the line ({@code unit_cost}, for margins).
	 * CREDIT_NOTE returning goods: SALE_RETURN_IN at the unit cost of the original sale line (BLUEPRINT Group 3).
	 */
	private void moveStock(SalesDocument doc, List<SalesDocumentLine> docLines) {
		boolean returning = doc.is(SalesDocument.CREDIT_NOTE);
		Map<Long, ProductInfo> products = returning
				? catalog.products(docLines.stream().map(SalesDocumentLine::getProductId).toList()) : Map.of();
		List<StockMoveRequest> moves = new ArrayList<>();
		for (SalesDocumentLine line : docLines) {
			if (returning) {
				BigDecimal cost = line.getUnitCost() != null ? line.getUnitCost()
						: products.get(line.getProductId()).costPrice();
				line.unitCost(cost);
				moves.add(new StockMoveRequest(doc.getDepotId(), line.getProductId(), line.getLotId(),
						MoveType.SALE_RETURN_IN, line.getQtyBase(), cost, MoveSource.SALES_LINE, line.getId()));
			}
			else {
				moves.add(StockMoveRequest.atCmup(doc.getDepotId(), line.getProductId(), line.getLotId(),
						MoveType.SALE_OUT, line.getQtyBase(), MoveSource.SALES_LINE, line.getId()));
			}
		}
		List<RecordedMove> recorded = ledger.record(moves);
		if (!returning) {
			Map<Long, SalesDocumentLine> byId = docLines.stream()
				.collect(Collectors.toMap(SalesDocumentLine::getId, Function.identity()));
			recorded.forEach(m -> byId.get(m.sourceLineId()).unitCost(m.unitCost()));
		}
	}

	/**
	 * Only PROFORMA and DELIVERY can be cancelled (an invoice is corrected by a credit note). A delivery on an invoice
	 * (even a draft one) can't (DELIVERY_INVOICED); otherwise its moves are reversed (the goods come back to the
	 * depot, the CMUP does not change) and it no longer counts in the customer's open deliveries.
	 */
	public SalesDto.Detail cancel(long id, String reason) {
		SalesDocument doc = lock(id);
		if (!doc.is(SalesDocument.PROFORMA) && !doc.is(SalesDocument.DELIVERY)) {
			throw Errors.conflict("NOT_CANCELLABLE",
					"Une facture ou un avoir ne s'annule pas : faites un avoir.", Map.of("docType", doc.getDocType()));
		}
		if (!doc.isValidated()) {
			throw Errors.notValidated(doc.getStatus());
		}
		long companyId = doc.getCompanyId();
		if (doc.is(SalesDocument.DELIVERY)) {
			List<SalesInvoiceDelivery> invoiced = links.findByCompanyIdAndDeliveryIdIn(companyId, List.of(doc.getId()));
			if (!invoiced.isEmpty()) {
				throw Errors.conflict("DELIVERY_INVOICED",
						"Ce bon de livraison est sur une facture : il ne peut pas être annulé.",
						Map.of("invoiceId", invoiced.getFirst().getInvoiceId()));
			}
			List<Long> lineIds = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, doc.getId()).stream()
				.map(SalesDocumentLine::getId).toList();
			ledger.reverse(MoveSource.SALES_LINE, lineIds);
		}
		doc.cancel(reason, currentUserId());
		documents.flush();
		java.util.Map<String, Object> after = auditValues(doc);
		after.put("cancelReason", reason);
		audit.record("sales_document", doc.getId(), "SALES_CANCEL", AuditTrail.values("status", SalesDocument.VALIDATED),
				after);
		BusinessLog.log("document_cancelled", "type", doc.getDocType(), "id", doc.getId(), "number", doc.getNumber());
		return read.detail(doc);
	}

	/** The document to validate / cancel, locked; 404 NOT_FOUND if it is in a depot the user may not use. */
	private SalesDocument lock(long id) {
		SalesDocument doc = lockSource(id);
		DepotAccess.requireReadable(doc.getDepotId());
		return doc;
	}

	/** A source document (proforma, deliveries, invoice), locked. Its depot was checked when the draft was saved. */
	private SalesDocument lockSource(long id) {
		return documents.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
	}

	private static void requireStillValidated(SalesDocument source) {
		if (!source.isValidated()) {
			throw Errors.conflict("SOURCE_NOT_VALIDATED", "Le document d'origine n'est plus validé.",
					Map.of("id", source.getId(), "status", source.getStatus()));
		}
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

}
