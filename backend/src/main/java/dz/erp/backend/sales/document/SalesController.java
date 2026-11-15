package dz.erp.backend.sales.document;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.printing.PdfResponse;
import dz.erp.backend.printing.PrintLanguage;
import dz.erp.backend.sales.stampduty.StampDutyRules;
import dz.erp.backend.shared.time.AlgeriaTime;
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
 * GET    /api/sales/documents?docType=&status=&customerId=&depotId=&from=&to=&q=&counterSale=&page=&size=&sort=
 *                                                                     sales.view
 * GET    /api/sales/documents/{id}                                    sales.view (unitCost: + masterdata.cost.view)
 * POST   /api/sales/documents             draft → 201               sales.create (CREDIT_NOTE: sales.credit_note)
 * PUT    /api/sales/documents/{id}        draft only                sales.create (CREDIT_NOTE: sales.credit_note)
 * DELETE /api/sales/documents/{id}        draft only → 204          sales.create (CREDIT_NOTE: sales.credit_note)
 * POST   /api/sales/documents/{id}/validate  {acceptBelowCost?, acceptCreditLimitOverride?}
 *                                                                     sales.validate (CREDIT_NOTE: sales.credit_note)
 * POST   /api/sales/documents/{id}/cancel    {reason}                 sales.cancel (PROFORMA, DELIVERY)
 * POST   /api/sales/documents/{id}/convert   {targetType, depotId?, docDate?} → 201   sales.create (validated PROFORMA)
 * GET    /api/sales/documents/{id}/margin                             sales.view + masterdata.cost.view
 * GET    /api/sales/documents/{id}/pdf?lang=fr|ar|bilingual&prices=true|false   application/pdf   sales.view
 * GET    /api/sales/documents/{id}/ticket?lang=   80 mm, counter-sale invoices only   application/pdf   sales.view
 * GET    /api/sales/deliveries/not-invoiced?customerId=               sales.view
 * GET    /api/sales/customers/{id}/exposure   balance, open deliveries, credit limit, available
 *                                                                     sales.view or sales.counter
 * GET    /api/sales/settings   what the sales / print screens need of the company settings (max discount,
 *                              default print language, tax regime, today's stamp duty brackets)  sales.view or sales.counter or purchases.view
 * POST   /api/sales/counter                  counter sale → 201       sales.counter
 * </pre>
 * Inside the requests: sales.price_override (prices / discounts), sales.credit_override (credit limit),
 * masterdata.cost.view (below-cost confirmation). Sort: docDate (default, newest first), number, totalTtc,
 * createdAt, customerName.
 * PDF: lang left out = the company's default (document_language); prices=false only changes a delivery note (the
 * other documents always print their prices); a draft prints with a "BROUILLON" watermark and no number.
 */
@RestController
@RequestMapping("/api/sales")
class SalesController {

	private final SalesReadService read;

	private final SalesDraftService drafts;

	private final SalesValidationService validation;

	private final SalesCounterService counter;

	private final SalesPrintService print;

	private final SalesExposure exposure;

	private final CompanyDirectory companies;

	private final StampDutyRules stampDuty;

	SalesController(SalesReadService read, SalesDraftService drafts, SalesValidationService validation,
			SalesCounterService counter, SalesPrintService print, SalesExposure exposure, CompanyDirectory companies,
			StampDutyRules stampDuty) {
		this.exposure = exposure;
		this.companies = companies;
		this.stampDuty = stampDuty;
		this.read = read;
		this.drafts = drafts;
		this.validation = validation;
		this.counter = counter;
		this.print = print;
	}

	@GetMapping("/documents")
	@PreAuthorize(SalesAccess.VIEW)
	PageResponse<SalesDto.ListItem> list(
			@RequestParam(required = false) @Pattern(regexp = "PROFORMA|DELIVERY|INVOICE|CREDIT_NOTE") String docType,
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|VALIDATED|CANCELLED") String status,
			@RequestParam(required = false) @Positive Long customerId,
			@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) Boolean counterSale,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return read.list(new SalesReadService.Filter(docType, status, customerId, depotId, from, to, Inputs.clean(q),
				counterSale), PageRequests.of(page, size, sort, SalesReadService.SORTABLE, "docDate,desc"));
	}

	@GetMapping("/documents/{id}")
	@PreAuthorize(SalesAccess.VIEW)
	SalesDto.Detail get(@PathVariable long id) {
		return read.get(id);
	}

	@PostMapping("/documents")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(SalesAccess.EDIT)
	SalesDto.Detail create(@Valid @RequestBody SalesDto.Request body) {
		return drafts.create(body);
	}

	@PutMapping("/documents/{id}")
	@PreAuthorize(SalesAccess.EDIT)
	SalesDto.Detail update(@PathVariable long id, @Valid @RequestBody SalesDto.Request body) {
		return drafts.update(id, body);
	}

	@DeleteMapping("/documents/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(SalesAccess.EDIT)
	void delete(@PathVariable long id) {
		drafts.delete(id);
	}

	@PostMapping("/documents/{id}/validate")
	@PreAuthorize(SalesAccess.VALIDATE)
	SalesDto.Detail validate(@PathVariable long id, @RequestBody(required = false) SalesDto.ValidateRequest body) {
		return validation.validate(id, body != null && body.accepts(), body != null && body.acceptsCreditOverride());
	}

	@PostMapping("/documents/{id}/cancel")
	@PreAuthorize(SalesAccess.CANCEL)
	SalesDto.Detail cancel(@PathVariable long id, @Valid @RequestBody SalesDto.CancelRequest body) {
		return validation.cancel(id, body.reason());
	}

	@PostMapping("/documents/{id}/convert")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(SalesAccess.CREATE)
	SalesDto.Detail convert(@PathVariable long id, @Valid @RequestBody SalesDto.ConvertRequest body) {
		return drafts.convert(id, body);
	}

	@GetMapping("/documents/{id}/margin")
	@PreAuthorize(SalesAccess.MARGIN)
	SalesDto.Margin margin(@PathVariable long id) {
		return read.margin(id);
	}

	@GetMapping("/documents/{id}/pdf")
	@PreAuthorize(SalesAccess.VIEW)
	ResponseEntity<byte[]> pdf(@PathVariable long id, @RequestParam(required = false) String lang,
			@RequestParam(required = false, defaultValue = "true") boolean prices) {
		SalesPrintService.Pdf pdf = print.pdf(id, PrintLanguage.fromParam(lang), prices);
		return PdfResponse.inline(pdf.content(), pdf.fileName());
	}

	@GetMapping("/documents/{id}/ticket")
	@PreAuthorize(SalesAccess.VIEW)
	ResponseEntity<byte[]> ticket(@PathVariable long id, @RequestParam(required = false) String lang) {
		SalesPrintService.Pdf pdf = print.ticket(id, PrintLanguage.fromParam(lang));
		return PdfResponse.inline(pdf.content(), pdf.fileName());
	}

	@GetMapping("/deliveries/not-invoiced")
	@PreAuthorize(SalesAccess.VIEW)
	List<SalesDto.ListItem> deliveriesNotInvoiced(@RequestParam @Positive long customerId) {
		return read.deliveriesNotInvoiced(customerId);
	}

	/**
	 * The company settings the sales screens need, readable without platform.settings.edit (a salesperson must know
	 * the maximum discount; every printing user the default language).
	 */
	@GetMapping("/settings")
	@PreAuthorize(SalesAccess.VIEW_OR_COUNTER + " or hasAuthority('purchases.view')")
	SalesDto.Settings settings() {
		List<SalesDto.StampBracket> brackets = stampDuty.bracketsFor(AlgeriaTime.today()).stream()
			.map(b -> new SalesDto.StampBracket(b.amountFrom(), b.amountTo(), b.ratePct(), b.minAmount()))
			.toList();
		return new SalesDto.Settings(companies.currentMaxDiscountPct(), companies.currentDocumentLanguage(),
				companies.currentTaxRegime(), brackets);
	}

	@GetMapping("/customers/{id}/exposure")
	@PreAuthorize(SalesAccess.VIEW_OR_COUNTER)
	SalesDto.Exposure exposure(@PathVariable long id) {
		return exposure.exposure(id);
	}

	@PostMapping("/counter")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(SalesAccess.COUNTER)
	SalesDto.Detail counter(@Valid @RequestBody SalesDto.CounterRequest body) {
		return counter.sell(body);
	}

}
