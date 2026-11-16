package dz.erp.backend.purchases.document;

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

/** JSON shapes of /api/purchases. Costs (unitCost) are null, so absent, without masterdata.cost.view. */
public final class PurchaseDto {

	static final int MAX_LINES = 500;

	private PurchaseDto() {
	}

	/**
	 * Create / update a DRAFT (PUT = the whole draft, lines included).
	 *
	 * @param docType           ORDER, RECEIPT, INVOICE, CREDIT_NOTE (can't change after creation)
	 * @param docDate           null = today (Algiers)
	 * @param stampDuty         INVOICE only: the amount printed on the supplier's bill
	 * @param sourceDocumentId  RECEIPT: the validated order it receives (optional); CREDIT_NOTE: the validated
	 *                          invoice it corrects (required)
	 * @param receiptIds        INVOICE: the validated receptions it bills; empty = direct invoice (moves stock)
	 * @param returnsGoods      CREDIT_NOTE: true = goods sent back (stock out), false = price correction only
	 * @param lines             not allowed for an invoice from receptions (copied from them)
	 */
	public record Request(@NotNull @Pattern(regexp = "ORDER|RECEIPT|INVOICE|CREDIT_NOTE") String docType,
			@NotNull @Positive Long supplierId, @NotNull @Positive Long depotId, LocalDate docDate,
			LocalDate dueDate,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal globalDiscountPct,
			@Pattern(regexp = "CASH|CHEQUE|TRANSFER|CARD|TERM") String paymentMethod,
			@Size(max = FieldLimits.CODE) String supplierInvoiceNumber, LocalDate supplierInvoiceDate,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal stampDuty, @Positive Long sourceDocumentId,
			@Size(max = 100) List<@NotNull @Positive Long> receiptIds, Boolean returnsGoods,
			@Size(max = FieldLimits.NOTES) String notes,
			@NotNull @Size(max = MAX_LINES) List<@Valid @NotNull LineRequest> lines, Long version) {

		public Request {
			supplierInvoiceNumber = Inputs.clean(supplierInvoiceNumber);
			notes = Inputs.clean(notes);
			receiptIds = receiptIds == null ? List.of() : receiptIds.stream().distinct().toList();
		}

	}

	/**
	 * @param productId    required, except on a line copied from a source line (then taken from it)
	 * @param packagingId  null = base unit
	 * @param lotNumber    + expiryDate: documents that move stock, products tracked by lot / expiry (required there)
	 * @param quantity     in the packaging (or base unit)
	 * @param unitPriceHt  per packaging (or base unit); null on a copied line = the source line's price
	 * @param discountPct  null = 0 (or the source line's)
	 * @param sourceLineId RECEIPT from an order: the order line; CREDIT_NOTE: the invoice line
	 */
	public record LineRequest(@Positive Long productId, @Positive Long packagingId,
			@Size(max = FieldLimits.CODE) String lotNumber, LocalDate expiryDate,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 3) BigDecimal quantity,
			@DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal unitPriceHt,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPct,
			@Positive Long sourceLineId) {

		public LineRequest {
			lotNumber = Inputs.clean(lotNumber);
		}

	}

	public record CancelRequest(@NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public CancelRequest {
			reason = Inputs.clean(reason);
		}

	}

	/** @param allocationMethod VALUE (default) or QUANTITY */
	public record LandedCostRequest(@NotBlank @Size(max = FieldLimits.NAME) String description,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 16, fraction = 2) BigDecimal amountHt,
			@Positive Long supplierId, @Pattern(regexp = "VALUE|QUANTITY") String allocationMethod) {

		public LandedCostRequest {
			description = Inputs.clean(description);
			allocationMethod = allocationMethod == null ? PurchaseLandedCost.VALUE : allocationMethod;
		}

	}

	// ---------- answers ----------

	/**
	 * @param receptionStatus validated orders only: NOT_RECEIVED, PARTIALLY_RECEIVED, FULLY_RECEIVED, CLOSED (the
	 *                        remaining quantity was closed: « Soldée »)
	 * @param paymentStatus   validated invoices only: UNPAID, PARTIAL, PAID (computed, never stored)
	 * @param remainingTtc    validated invoices only: TTC - validated credit notes - allocations of counting payments
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ListItem(long id, String docType, String status, String number, LocalDate docDate, long supplierId,
			String supplierName, String supplierInvoiceNumber, long depotId, boolean movesStock, BigDecimal totalHt,
			BigDecimal totalTtc, String receptionStatus, Instant createdAt, String paymentStatus,
			BigDecimal remainingTtc) {
	}

	/**
	 * Paid status of a VALIDATED supplier invoice (rule in {@code shared.totals.InvoiceSettlement}).
	 *
	 * @param paid allocations of counting payments OUT (validated, not bounced, not cancelled)
	 */
	public record Settlement(BigDecimal creditedTtc, BigDecimal paid, BigDecimal remainingTtc, String status) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Detail(long id, String docType, String status, String number, LocalDate docDate, LocalDate dueDate,
			String currency, long depotId, String depotCode, Supplier supplier, String companyTaxRegime,
			String supplierInvoiceNumber, LocalDate supplierInvoiceDate, boolean movesStock, String paymentMethod,
			Totals totals, Settlement settlement, List<TaxLine> taxes, List<Line> lines, List<LandedCost> landedCosts,
			Long sourceDocumentId, String sourceDocumentNumber, List<DocumentRef> receipts, DocumentRef invoicedBy,
			String receptionStatus, String notes, Instant validatedAt, Long validatedBy, Instant cancelledAt,
			Long cancelledBy, String cancelReason, Instant createdAt, Instant updatedAt, Instant closedAt,
			Long closedBy, String closeReason, long version) {
	}

	/** ORDER: close the remaining quantity (« soldée »): the reason is required. */
	public record CloseRequest(@jakarta.validation.constraints.NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public CloseRequest {
			reason = Inputs.clean(reason);
		}

	}

	/** The supplier as copied on the document (snapshot). */
	public record Supplier(long id, String name, String address, String wilaya, String rc, String nif, String nis,
			String ai) {
	}

	public record Totals(BigDecimal globalDiscountPct, BigDecimal subtotalHt, BigDecimal globalDiscountAmount,
			BigDecimal totalHt, BigDecimal totalTva, BigDecimal stampDuty, BigDecimal totalTtc,
			BigDecimal landedCostTotal) {
	}

	public record TaxLine(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	/**
	 * @param unitCost          per base unit, set at validation; only with masterdata.cost.view
	 * @param receivedQtyBase   ORDER lines: received by validated receptions
	 * @param remainingQtyBase  ORDER lines: still to receive (never below 0)
	 * @param returnedQtyBase   INVOICE lines: sent back by validated credit notes
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(long id, int lineNo, long productId, String productCode, String description,
			String descriptionAr, Long packagingId,
			String packagingName, Long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity,
			BigDecimal qtyBase, String baseUnitCode, BigDecimal unitPriceHt, BigDecimal discountPct, long taxRateId,
			BigDecimal taxRatePct, BigDecimal lineTotalHt, BigDecimal landedCostAmount, BigDecimal unitCost,
			Long sourceLineId, BigDecimal receivedQtyBase, BigDecimal remainingQtyBase, BigDecimal returnedQtyBase) {
	}

	public record LandedCost(long id, String description, BigDecimal amountHt, Long supplierId,
			String allocationMethod) {
	}

	public record DocumentRef(long id, String docType, String status, String number) {
	}

	/**
	 * The last purchase price of a product (in a packaging, or the base unit) - see PurchaseLastPrices.
	 *
	 * @param found         false = never bought in this packaging: every other field is absent
	 * @param unitPriceHt   the price of that line, per packaging (or base unit), before discounts
	 * @param sameSupplier  true when it comes from the supplier asked for, false = another supplier (fallback)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record LastPrice(boolean found, long productId, Long packagingId, java.math.BigDecimal unitPriceHt,
			java.math.BigDecimal discountPct, Long supplierId, String supplierName, boolean sameSupplier,
			Long documentId, String docType, String number, LocalDate docDate) {
	}

}
