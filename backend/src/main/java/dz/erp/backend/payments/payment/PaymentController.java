package dz.erp.backend.payments.payment;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.printing.PdfResponse;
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
 * GET    /api/payments/payments?direction=&status=&method=&customerId=&supplierId=&from=&to=&q=&instrumentStatus=
 *                              &page=&size=&sort=                                                   payments.view
 * GET    /api/payments/payments/{id}                                                                payments.view
 * POST   /api/payments/payments            draft (+ allocations / autoAllocate) → 201   IN: payments.receive, OUT: payments.pay
 * PUT    /api/payments/payments/{id}       draft only                                   same
 * DELETE /api/payments/payments/{id}       draft only → 204                             same
 * POST   /api/payments/payments/{id}/validate                                           same
 * POST   /api/payments/payments/{id}/allocate    {allocations | autoAllocate}  (validated)    same
 * POST   /api/payments/payments/{id}/unallocate  {allocationIds}               (validated)    same
 * POST   /api/payments/payments/{id}/cancel      {reason}                                     payments.cancel
 * GET    /api/payments/payments/{id}/pdf?lang=fr|ar|bilingual   Reçu de paiement / Bon de décaissement   payments.view
 * GET    /api/payments/instruments?instrumentStatus=&direction=&method=&dueWithinDays=&page=&size=&sort=  payments.view
 * POST   /api/payments/instruments/deposit  {paymentIds, treasuryAccountId}  IN_HAND → DEPOSITED     payments.receive
 * POST   /api/payments/payments/{id}/clear  {treasuryAccountId?}  → CLEARED (+ movement)   IN: receive, OUT: pay
 * POST   /api/payments/payments/{id}/bounce {reason}  → BOUNCED (+ reversal if cleared)        payments.cancel
 * GET    /api/payments/open-items?partnerType=CUSTOMER|SUPPLIER&partnerId=   what is left to pay   payments.view
 * GET    /api/payments/refund-items?partnerType=CUSTOMER|SUPPLIER&partnerId= what a refund can pay back (credit
 *                                                                         notes on over-paid invoices, advances)
 * </pre>
 * Sort of the list: paymentDate (default, newest first), number, amount, createdAt. Instruments: instrumentDueDate
 * (default, soonest first), paymentDate, amount.
 */
@RestController
@RequestMapping("/api/payments")
class PaymentController {

	private final PaymentReads reads;

	private final PaymentDrafts drafts;

	private final PaymentActions actions;

	private final PaymentInstruments instruments;

	private final PaymentPrintService print;

	PaymentController(PaymentReads reads, PaymentDrafts drafts, PaymentActions actions,
			PaymentInstruments instruments, PaymentPrintService print) {
		this.reads = reads;
		this.drafts = drafts;
		this.actions = actions;
		this.instruments = instruments;
		this.print = print;
	}

	@GetMapping("/payments")
	@PreAuthorize(PaymentAccess.VIEW)
	PageResponse<PaymentDto.ListItem> list(@RequestParam(required = false) @Pattern(regexp = "IN|OUT") String direction,
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|VALIDATED|CANCELLED") String status,
			@RequestParam(required = false) @Pattern(regexp = PaymentDto.METHODS) String method,
			@RequestParam(required = false) @Positive Long customerId,
			@RequestParam(required = false) @Positive Long supplierId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) @Pattern(regexp = "IN_HAND|DEPOSITED|CLEARED|BOUNCED") String instrumentStatus,
			@RequestParam(required = false) @Positive Long treasuryAccountId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return reads.list(new PaymentReads.Filter(direction, status, method, customerId, supplierId, from, to,
				Inputs.clean(q), instrumentStatus, treasuryAccountId),
				PageRequests.of(page, size, sort, PaymentReads.SORTABLE, "paymentDate,desc"));
	}

	@GetMapping("/payments/{id}")
	@PreAuthorize(PaymentAccess.VIEW)
	PaymentDto.Detail get(@PathVariable long id) {
		return reads.get(id);
	}

	@PostMapping("/payments")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail create(@Valid @RequestBody PaymentDto.Request body) {
		return drafts.create(body);
	}

	@PutMapping("/payments/{id}")
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail update(@PathVariable long id, @Valid @RequestBody PaymentDto.Request body) {
		return drafts.update(id, body);
	}

	@DeleteMapping("/payments/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(PaymentAccess.WRITE)
	void delete(@PathVariable long id) {
		drafts.delete(id);
	}

	@PostMapping("/payments/{id}/validate")
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail validate(@PathVariable long id) {
		return actions.validate(id);
	}

	@PostMapping("/payments/{id}/allocate")
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail allocate(@PathVariable long id, @Valid @RequestBody PaymentDto.AllocateRequest body) {
		return actions.allocate(id, body);
	}

	@PostMapping("/payments/{id}/unallocate")
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail unallocate(@PathVariable long id, @Valid @RequestBody PaymentDto.UnallocateRequest body) {
		return actions.unallocate(id, body);
	}

	@PostMapping("/payments/{id}/cancel")
	@PreAuthorize(PaymentAccess.CANCEL)
	PaymentDto.Detail cancel(@PathVariable long id, @Valid @RequestBody PaymentDto.ReasonRequest body) {
		return actions.cancel(id, body.reason());
	}

	@GetMapping("/payments/{id}/pdf")
	@PreAuthorize(PaymentAccess.VIEW)
	ResponseEntity<byte[]> pdf(@PathVariable long id, @RequestParam(required = false) String lang) {
		PaymentPrintService.Pdf pdf = print.pdf(id, PrintLanguage.fromParam(lang));
		return PdfResponse.inline(pdf.content(), pdf.fileName());
	}

	@GetMapping("/instruments")
	@PreAuthorize(PaymentAccess.VIEW)
	PageResponse<PaymentDto.InstrumentItem> instruments(
			@RequestParam(required = false) @Pattern(regexp = "IN_HAND|DEPOSITED|CLEARED|BOUNCED") String instrumentStatus,
			@RequestParam(required = false) @Pattern(regexp = "IN|OUT") String direction,
			@RequestParam(required = false) @Pattern(regexp = "CHEQUE|TRAITE") String method,
			@RequestParam(required = false) @Min(0) @Max(3650) Integer dueWithinDays,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return reads.instruments(instrumentStatus, direction, method, dueWithinDays,
				PageRequests.of(page, size, sort, PaymentReads.INSTRUMENT_SORTABLE, "instrumentDueDate"));
	}

	@PostMapping("/instruments/deposit")
	@PreAuthorize(PaymentAccess.RECEIVE)
	List<PaymentDto.Detail> deposit(@Valid @RequestBody PaymentDto.DepositRequest body) {
		return instruments.deposit(body);
	}

	@PostMapping("/payments/{id}/clear")
	@PreAuthorize(PaymentAccess.WRITE)
	PaymentDto.Detail clear(@PathVariable long id, @Valid @RequestBody(required = false) PaymentDto.ClearRequest body) {
		return instruments.clear(id, body == null ? null : body.treasuryAccountId());
	}

	@PostMapping("/payments/{id}/bounce")
	@PreAuthorize(PaymentAccess.CANCEL)
	PaymentDto.Detail bounce(@PathVariable long id, @Valid @RequestBody PaymentDto.ReasonRequest body) {
		return instruments.bounce(id, body.reason());
	}

	@GetMapping("/open-items")
	@PreAuthorize(PaymentAccess.VIEW)
	PaymentDto.OpenItems openItems(@RequestParam @Pattern(regexp = "CUSTOMER|SUPPLIER") String partnerType,
			@RequestParam @Positive long partnerId) {
		return reads.openItems(partnerType, partnerId);
	}

	/** Refunds (prompt 24): OUT to a customer / IN from a supplier are allocated to these items. */
	@GetMapping("/refund-items")
	@PreAuthorize(PaymentAccess.VIEW)
	PaymentDto.OpenItems refundItems(@RequestParam @Pattern(regexp = "CUSTOMER|SUPPLIER") String partnerType,
			@RequestParam @Positive long partnerId) {
		return reads.refundItems(partnerType, partnerId);
	}

}
