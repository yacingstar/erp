package dz.erp.backend.purchases.document;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.printing.PdfResponse;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintLanguage;
import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET    /api/purchases/documents?docType=&status=&supplierId=&from=&to=&q=&page=&size=&sort=   purchases.view
 * GET    /api/purchases/documents/{id}                                                     purchases.view
 * POST   /api/purchases/documents                 draft → 201        purchases.create (CREDIT_NOTE: purchases.credit_note)
 * PUT    /api/purchases/documents/{id}            draft only         purchases.create (CREDIT_NOTE: purchases.credit_note)
 * DELETE /api/purchases/documents/{id}            draft only → 204   purchases.create (CREDIT_NOTE: purchases.credit_note)
 * POST   /api/purchases/documents/{id}/validate                      purchases.validate (CREDIT_NOTE: purchases.credit_note)
 * POST   /api/purchases/documents/{id}/cancel     {reason}           purchases.cancel (ORDER, RECEIPT)
 * GET    /api/purchases/documents/{id}/landed-costs                  purchases.view
 * POST   /api/purchases/documents/{id}/landed-costs            → 201 purchases.create (draft RECEIPT / direct INVOICE)
 * PUT    /api/purchases/documents/{id}/landed-costs/{costId}         purchases.create
 * DELETE /api/purchases/documents/{id}/landed-costs/{costId}         purchases.create
 * GET    /api/purchases/receipts/not-invoiced?supplierId=            purchases.view
 * GET    /api/purchases/last-price?productId=&packagingId=&supplierId=  purchases.view
 * GET    /api/purchases/documents/{id}/pdf?lang=fr|ar|bilingual&prices=true|false   ORDER only, application/pdf
 *                                                                                 purchases.view
 * </pre>
 * Sort: docDate (default, newest first), number, totalTtc, createdAt. unitCost only with masterdata.cost.view.
 */
@RestController
@RequestMapping("/api/purchases")
class PurchaseController {

	private final PurchaseReadService read;

	private final PurchaseDraftService drafts;

	private final PurchaseValidationService validation;

	private final PurchaseLastPrices lastPrices;

	private final PurchasePrintService print;

	PurchaseController(PurchaseReadService read, PurchaseDraftService drafts, PurchaseValidationService validation,
			PurchaseLastPrices lastPrices, PurchasePrintService print) {
		this.lastPrices = lastPrices;
		this.print = print;
		this.read = read;
		this.drafts = drafts;
		this.validation = validation;
	}

	@GetMapping("/documents")
	@PreAuthorize(PurchaseAccess.VIEW)
	PageResponse<PurchaseDto.ListItem> list(
			@RequestParam(required = false) @Pattern(regexp = "ORDER|RECEIPT|INVOICE|CREDIT_NOTE") String docType,
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|VALIDATED|CANCELLED") String status,
			@RequestParam(required = false) @Positive Long supplierId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return read.list(new PurchaseReadService.Filter(docType, status, supplierId, from, to, Inputs.clean(q)),
				PageRequests.of(page, size, sort, PurchaseReadService.SORTABLE, "docDate,desc"));
	}

	@GetMapping("/documents/{id}")
	@PreAuthorize(PurchaseAccess.VIEW)
	PurchaseDto.Detail get(@PathVariable long id) {
		return read.get(id);
	}

	@PostMapping("/documents")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(PurchaseAccess.EDIT)
	PurchaseDto.Detail create(@Valid @RequestBody PurchaseDto.Request body) {
		return drafts.create(body);
	}

	@PutMapping("/documents/{id}")
	@PreAuthorize(PurchaseAccess.EDIT)
	PurchaseDto.Detail update(@PathVariable long id, @Valid @RequestBody PurchaseDto.Request body) {
		return drafts.update(id, body);
	}

	@DeleteMapping("/documents/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(PurchaseAccess.EDIT)
	void delete(@PathVariable long id) {
		drafts.delete(id);
	}

	@PostMapping("/documents/{id}/validate")
	@PreAuthorize(PurchaseAccess.VALIDATE)
	PurchaseDto.Detail validate(@PathVariable long id) {
		return validation.validate(id);
	}

	@PostMapping("/documents/{id}/cancel")
	@PreAuthorize(PurchaseAccess.CANCEL)
	PurchaseDto.Detail cancel(@PathVariable long id, @Valid @RequestBody PurchaseDto.CancelRequest body) {
		return validation.cancel(id, body.reason());
	}

	/** ORDER partly received: close the remaining quantity (« Soldée »), reason required (purchases.cancel). */
	@PostMapping("/documents/{id}/close")
	@PreAuthorize(PurchaseAccess.CANCEL)
	PurchaseDto.Detail close(@PathVariable long id, @Valid @RequestBody PurchaseDto.CloseRequest body) {
		return validation.close(id, body.reason());
	}

	/** The purchase order as a PDF (to send to the supplier); a draft prints with a "BROUILLON" watermark. */
	@GetMapping("/documents/{id}/pdf")
	@PreAuthorize(PurchaseAccess.VIEW)
	ResponseEntity<byte[]> pdf(@PathVariable long id, @RequestParam(required = false) String lang,
			@RequestParam(required = false, defaultValue = "true") boolean prices) {
		PrintLanguage language = PrintLanguage.fromParam(lang);
		PrintDocument doc = print.document(id, prices);
		return PdfResponse.inline(print.pdf(doc, language), PdfResponse.fileName(doc, id));
	}

	// ---------- landed costs ----------

	@GetMapping("/documents/{id}/landed-costs")
	@PreAuthorize(PurchaseAccess.VIEW)
	List<PurchaseDto.LandedCost> landedCosts(@PathVariable long id) {
		return drafts.landedCosts(id);
	}

	@PostMapping("/documents/{id}/landed-costs")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(PurchaseAccess.LANDED_COSTS)
	PurchaseDto.Detail addLandedCost(@PathVariable long id, @Valid @RequestBody PurchaseDto.LandedCostRequest body) {
		return drafts.addLandedCost(id, body);
	}

	@PutMapping("/documents/{id}/landed-costs/{costId}")
	@PreAuthorize(PurchaseAccess.LANDED_COSTS)
	PurchaseDto.Detail updateLandedCost(@PathVariable long id, @PathVariable long costId,
			@Valid @RequestBody PurchaseDto.LandedCostRequest body) {
		return drafts.updateLandedCost(id, costId, body);
	}

	@DeleteMapping("/documents/{id}/landed-costs/{costId}")
	@PreAuthorize(PurchaseAccess.LANDED_COSTS)
	PurchaseDto.Detail deleteLandedCost(@PathVariable long id, @PathVariable long costId) {
		return drafts.deleteLandedCost(id, costId);
	}

	// ---------- receptions to invoice ----------

	@GetMapping("/receipts/not-invoiced")
	@PreAuthorize(PurchaseAccess.VIEW)
	List<PurchaseDto.ListItem> receiptsNotInvoiced(@RequestParam @Positive long supplierId) {
		return read.receiptsNotInvoiced(supplierId);
	}

	// ---------- last purchase price (default price of a new line) ----------

	@GetMapping("/last-price")
	@PreAuthorize(PurchaseAccess.VIEW)
	PurchaseDto.LastPrice lastPrice(@RequestParam @Positive long productId,
			@RequestParam(required = false) @Positive Long packagingId,
			@RequestParam(required = false) @Positive Long supplierId) {
		return lastPrices.lastPrice(productId, packagingId, supplierId);
	}

}
