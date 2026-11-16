package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/sales. Costs (unitCost, margins) are null, so absent, without masterdata.cost.view. */
public final class SalesDto {

	static final int MAX_LINES = 500;

	static final String PAYMENT_METHODS = "CASH|CHEQUE|TRANSFER|CARD|TERM";

	private SalesDto() {
	}

	/**
	 * Create / update a DRAFT (PUT = the whole draft, lines included).
	 *
	 * @param docType          PROFORMA, DELIVERY, INVOICE, CREDIT_NOTE (can't change after creation)
	 * @param depotId          required, except on a CREDIT_NOTE (null = the depot of the invoice it corrects)
	 * @param docDate          null = today (Algiers)
	 * @param dueDate          null = docDate + the customer's payment terms
	 * @param paymentMethod    INVOICE: required to validate; CASH = stamp duty
	 * @param sourceDocumentId DELIVERY / INVOICE: the validated proforma it comes from (optional); CREDIT_NOTE: the
	 *                         validated invoice it corrects (required)
	 * @param deliveryIds      INVOICE: the validated deliveries it bills; empty = direct invoice (moves stock)
	 * @param returnsGoods     CREDIT_NOTE: true = goods come back (stock in), false = financial only
	 * @param lines            not allowed for an invoice from deliveries (copied from them)
	 */
	public record Request(@NotNull @Pattern(regexp = "PROFORMA|DELIVERY|INVOICE|CREDIT_NOTE") String docType,
			@NotNull @Positive Long customerId, @Positive Long depotId, LocalDate docDate,
			LocalDate dueDate,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal globalDiscountPct,
			@Pattern(regexp = PAYMENT_METHODS) String paymentMethod, @Positive Long sourceDocumentId,
			@Size(max = 100) List<@NotNull @Positive Long> deliveryIds, Boolean returnsGoods,
			@Size(max = FieldLimits.NOTES) String notes,
			@NotNull @Size(max = MAX_LINES) List<@Valid @NotNull LineRequest> lines, Long version) {

		public Request {
			notes = Inputs.clean(notes);
			deliveryIds = deliveryIds == null ? List.of() : deliveryIds.stream().distinct().toList();
		}

	}

	/**
	 * @param productId    required, except on a line copied from a source line (then taken from it)
	 * @param packagingId  null = base unit
	 * @param lotId        an existing lot (documents that move stock); empty for a tracked product = chosen FEFO at
	 *                     validation (the line may then be split over several lots)
	 * @param quantity     in the packaging (or base unit)
	 * @param unitPriceHt  null = the customer's price level price (or the source line's price)
	 * @param discountPct  null = 0 (or the source line's)
	 * @param sourceLineId a line of the source document: proforma line, or invoice line of a credit note
	 */
	public record LineRequest(@Positive Long productId, @Positive Long packagingId, @Positive Long lotId,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 3) BigDecimal quantity,
			@DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal unitPriceHt,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPct,
			@Positive Long sourceLineId) {
	}

	/**
	 * @param acceptBelowCost           the user saw BELOW_COST_CONFIRMATION_REQUIRED and confirms (needs
	 *                                  masterdata.cost.view)
	 * @param acceptCreditLimitOverride the user saw CREDIT_LIMIT_CONFIRMATION_REQUIRED and confirms (needs
	 *                                  sales.credit_override)
	 */
	public record ValidateRequest(Boolean acceptBelowCost, Boolean acceptCreditLimitOverride) {

		boolean accepts() {
			return Boolean.TRUE.equals(acceptBelowCost);
		}

		boolean acceptsCreditOverride() {
			return Boolean.TRUE.equals(acceptCreditLimitOverride);
		}

	}

	public record CancelRequest(@NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public CancelRequest {
			reason = Inputs.clean(reason);
		}

	}

	/** Proforma → a new DELIVERY or direct INVOICE draft with the proforma's lines. */
	public record ConvertRequest(@NotNull @Pattern(regexp = "DELIVERY|INVOICE") String targetType,
			@Positive Long depotId, LocalDate docDate) {
	}

	/**
	 * A counter sale: a direct invoice created AND validated in one step, with its payment (prompt 20): CASH, CHEQUE,
	 * TRANSFER and CARD create a validated payment IN allocated to the invoice in the same transaction; TERM = not paid
	 * now (no payment).
	 *
	 * @param customerId        null = the COMPTOIR customer
	 * @param paymentMethod     null = CASH (into the open cash session of the depot's cash box, else 409
	 *                          NO_OPEN_CASH_SESSION and nothing is saved)
	 * @param acceptBelowCost   the confirmations, as for a validation (and {@code acceptCreditLimitOverride})
	 * @param treasuryAccountId CARD / TRANSFER: the bank account (null = the company's only active BANK / CCP account)
	 * @param instrumentNumber  CHEQUE: required, with {@code instrumentBank}; due date and drawer optional
	 */
	public record CounterRequest(@Positive Long customerId, @NotNull @Positive Long depotId,
			@Pattern(regexp = PAYMENT_METHODS) String paymentMethod,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal globalDiscountPct,
			@Size(max = FieldLimits.NOTES) String notes, Boolean acceptBelowCost, Boolean acceptCreditLimitOverride,
			@NotNull @Size(min = 1, max = MAX_LINES) List<@Valid @NotNull LineRequest> lines,
			@Positive Long treasuryAccountId, @Size(max = FieldLimits.CODE) String instrumentNumber,
			@Size(max = FieldLimits.NAME) String instrumentBank, LocalDate instrumentDueDate,
			@Size(max = FieldLimits.NAME) String drawerName) {

		public CounterRequest {
			notes = Inputs.clean(notes);
			instrumentNumber = Inputs.clean(instrumentNumber);
			instrumentBank = Inputs.clean(instrumentBank);
			drawerName = Inputs.clean(drawerName);
		}

	}

	// ---------- answers ----------

	/**
	 * @param paymentStatus VALIDATED invoices only (else null): UNPAID, PARTIAL or PAID (computed, never stored)
	 * @param remainingTtc  VALIDATED invoices only: TTC - validated credit notes - allocations of counting payments
	 */
	public record ListItem(long id, String docType, String status, String number, LocalDate docDate,
			LocalDate dueDate, long customerId, String customerName, long depotId, boolean movesStock,
			boolean counterSale, String paymentMethod, BigDecimal totalHt, BigDecimal totalTtc, Instant createdAt,
			String paymentStatus, BigDecimal remainingTtc) {
	}

	/**
	 * Paid status of a VALIDATED invoice (BLUEPRINT Group 6, rule in {@code shared.totals.InvoiceSettlement}).
	 *
	 * @param creditedTtc  TTC of its validated credit notes
	 * @param paid         allocations of counting payments (validated, not bounced, not cancelled)
	 * @param remainingTtc totalTtc - creditedTtc - paid (negative = paid too much)
	 * @param status       UNPAID, PARTIAL or PAID
	 */
	public record Settlement(BigDecimal creditedTtc, BigDecimal paid, BigDecimal remainingTtc, String status) {
	}

	/**
	 * @param companyTaxRegime   OUR regime for this document: the validation snapshot, or the current one on a draft
	 *                           (NORMAL / IFU: IFU = no TVA, "non assujetti" mention)
	 * @param stampDutyNoBracket INVOICE paid CASH only: true = no stamp duty bracket applies to this amount at the
	 *                           document date (stamp duty 0); the screen warns. Absent otherwise.
	 * @param invoicedBy         DELIVERY: the invoice that bills it (even a draft one)
	 * @param derived            documents made from this one (proforma → deliveries / invoices, invoice → credit notes)
	 * @param settlement         VALIDATED invoices only: credit notes, payments, remaining, UNPAID / PARTIAL / PAID
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Detail(long id, String docType, String status, String number, LocalDate docDate, LocalDate dueDate,
			String currency, long depotId, String depotCode, Customer customer, String companyTaxRegime,
			long priceLevelId, boolean movesStock,
			boolean counterSale, String paymentMethod, Totals totals, Settlement settlement, List<TaxLine> taxes,
			Boolean stampDutyNoBracket,
			List<Line> lines, Long sourceDocumentId, String sourceDocumentType, String sourceDocumentNumber,
			List<DocumentRef> deliveries, DocumentRef invoicedBy, List<DocumentRef> derived, String notes,
			Instant validatedAt, Long validatedBy, Instant cancelledAt, Long cancelledBy, String cancelReason,
			Instant createdAt, Instant updatedAt, long version) {
	}

	/** The customer as copied on the document (snapshot). */
	public record Customer(long id, String name, String address, String wilaya, String rc, String nif, String nis,
			String ai, String taxRegime, boolean tvaExempt) {
	}

	public record Totals(BigDecimal globalDiscountPct, BigDecimal subtotalHt, BigDecimal globalDiscountAmount,
			BigDecimal totalHt, BigDecimal totalTva, BigDecimal stampDuty, BigDecimal totalTtc) {
	}

	public record TaxLine(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	/**
	 * @param descriptionAr   the Arabic designation (snapshot), absent when the product has none
	 * @param unitCost        per base unit (CMUP the goods left with, or came back at); only with masterdata.cost.view
	 * @param returnedQtyBase INVOICE lines: brought back by validated credit notes
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(long id, int lineNo, long productId, String productCode, String description,
			String descriptionAr, Long packagingId,
			String packagingName, Long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity,
			BigDecimal qtyBase, String baseUnitCode, BigDecimal unitPriceHt, BigDecimal discountPct, long taxRateId,
			BigDecimal taxRatePct, BigDecimal lineTotalHt, BigDecimal unitCost, Long sourceLineId,
			BigDecimal returnedQtyBase) {
	}

	public record DocumentRef(long id, String docType, String status, String number) {
	}

	/**
	 * GET /settings: what the sales screens need of the company settings.
	 *
	 * @param maxDiscountPct   highest line / global discount % without sales.price_override
	 * @param documentLanguage default print language: FR, AR, BILINGUAL
	 * @param taxRegime        the company's current regime: NORMAL / IFU (IFU = no TVA on its sales)
	 * @param stampDutyBrackets the brackets that apply today (for the live preview of a cash invoice)
	 */
	public record Settings(BigDecimal maxDiscountPct, String documentLanguage, String taxRegime,
			List<StampBracket> stampDutyBrackets) {
	}

	/** @param amountTo null = no upper limit */
	public record StampBracket(BigDecimal amountFrom, BigDecimal amountTo, BigDecimal ratePct, BigDecimal minAmount) {
	}

	/**
	 * GET /customers/{id}/exposure: the customer's credit position (computed, never stored).
	 *
	 * @param refunds        refunds paid back to the customer (payments OUT, prompt 24)
	 * @param balance        openingBalance + invoices - creditNotes - paymentsIn + refunds
	 * @param openDeliveries validated deliveries not on a validated invoice yet (TTC)
	 * @param creditLimit    null = no limit (always null for COMPTOIR, never limited)
	 * @param available      creditLimit - balance - openDeliveries (negative = already over); null without limit
	 */
	public record Exposure(long customerId, String customerCode, String customerName, boolean counterCustomer,
			boolean active, long priceLevelId, String priceLevelName, int paymentTermsDays, String taxRegime,
			boolean tvaExempt, BigDecimal openingBalance, BigDecimal invoices, BigDecimal creditNotes,
			BigDecimal paymentsIn, BigDecimal refunds, BigDecimal balance, BigDecimal openDeliveries,
			BigDecimal creditLimit, BigDecimal available) {
	}

	/**
	 * Margin of a document (masterdata.cost.view). {@code estimated} = some line has no cost yet (draft, proforma):
	 * the product's current CMUP is used for it.
	 */
	public record Margin(long documentId, String docType, String number, List<MarginLine> lines,
			BigDecimal netHt, BigDecimal cost, BigDecimal margin, BigDecimal marginPct, boolean estimated) {
	}

	/**
	 * @param netHt    line total HT minus its share of the global discount
	 * @param unitCost per base unit
	 * @param cost     round(qty_base x unit cost, 2)
	 * @param marginPct margin / net HT x 100 (null when net HT is 0)
	 */
	public record MarginLine(int lineNo, long productId, String productCode, BigDecimal qtyBase, BigDecimal netHt,
			BigDecimal unitCost, BigDecimal cost, BigDecimal margin, BigDecimal marginPct) {
	}

}
