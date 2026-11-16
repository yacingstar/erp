package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/payments. Amounts in the payment currency (DZD in v1), always positive. */
public final class PaymentDto {

	static final String METHODS = "CASH|CHEQUE|TRAITE|TRANSFER|CARD";

	static final int MAX_ALLOCATIONS = 200;

	private PaymentDto() {
	}

	/**
	 * Create / update a DRAFT payment (PUT = the whole draft, allocations included).
	 *
	 * @param direction         IN (from a customer: customerId) or OUT (to a supplier: supplierId); can't change
	 * @param paymentDate       null = today (Algiers)
	 * @param treasuryAccountId CASH: a cash box; TRANSFER / CARD: a BANK / CCP account (required to validate);
	 *                          CHEQUE / TRAITE received: none (chosen at the deposit); paid: optional, the BANK / CCP
	 *                          account it is drawn on
	 * @param instrumentNumber  CHEQUE / TRAITE: number and bank required to validate; TRAITE: due date too
	 * @param allocations       invoices / opening balance this payment pays (each <= what remains to pay, total <=
	 *                          amount); the rest is an advance
	 * @param autoAllocate      true = the server allocates the amount to the oldest due items first (then
	 *                          {@code allocations} must be empty)
	 */
	public record Request(@NotNull @Pattern(regexp = "IN|OUT") String direction, @Positive Long customerId,
			@Positive Long supplierId, LocalDate paymentDate, @NotNull @Pattern(regexp = METHODS) String method,
			@NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
			@Positive Long treasuryAccountId, @Size(max = FieldLimits.CODE) String instrumentNumber,
			@Size(max = FieldLimits.NAME) String instrumentBank, LocalDate instrumentDueDate,
			@Size(max = FieldLimits.NAME) String drawerName, @Size(max = FieldLimits.NOTES) String notes,
			@Size(max = MAX_ALLOCATIONS) List<@Valid @NotNull AllocationRequest> allocations, Boolean autoAllocate,
			Long version) {

		public Request {
			instrumentNumber = Inputs.clean(instrumentNumber);
			instrumentBank = Inputs.clean(instrumentBank);
			drawerName = Inputs.clean(drawerName);
			notes = Inputs.clean(notes);
			allocations = allocations == null ? List.of() : allocations;
		}

	}

	/**
	 * One target, exactly one of: {@code invoiceId} (a validated invoice of the partner), {@code openingBalanceId};
	 * for a REFUND (OUT to a customer, IN from a supplier): {@code creditNoteId} (a validated credit note of the
	 * partner on an invoice paid too much) or {@code refundedPaymentId} (an earlier payment whose advance is paid back).
	 */
	public record AllocationRequest(@Positive Long invoiceId, @Positive Long openingBalanceId,
			@Positive Long creditNoteId, @Positive Long refundedPaymentId,
			@NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount) {

		/** A normal allocation (invoice or opening balance). */
		public static AllocationRequest of(Long invoiceId, Long openingBalanceId, BigDecimal amount) {
			return new AllocationRequest(invoiceId, openingBalanceId, null, null, amount);
		}

		int targetCount() {
			return (invoiceId == null ? 0 : 1) + (openingBalanceId == null ? 0 : 1) + (creditNoteId == null ? 0 : 1)
					+ (refundedPaymentId == null ? 0 : 1);
		}

		String targetField() {
			return invoiceId != null ? "invoiceId" : openingBalanceId != null ? "openingBalanceId"
					: creditNoteId != null ? "creditNoteId" : "refundedPaymentId";
		}

		Long targetId() {
			return invoiceId != null ? invoiceId : openingBalanceId != null ? openingBalanceId
					: creditNoteId != null ? creditNoteId : refundedPaymentId;
		}

	}

	/** Allocate more of a VALIDATED payment (its advance): explicit targets, or {@code autoAllocate}. */
	public record AllocateRequest(@Size(max = MAX_ALLOCATIONS) List<@Valid @NotNull AllocationRequest> allocations,
			Boolean autoAllocate) {

		public AllocateRequest {
			allocations = allocations == null ? List.of() : allocations;
		}

	}

	public record UnallocateRequest(@NotNull @Size(min = 1, max = MAX_ALLOCATIONS) List<@NotNull @Positive Long> allocationIds) {
	}

	/** Cancel a payment / bounce a cheque or traite: the reason is required. */
	public record ReasonRequest(@NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public ReasonRequest {
			reason = Inputs.clean(reason);
		}

	}

	/** Deposit cheques / traites received (IN_HAND) on a BANK / CCP account, one or many at once. */
	public record DepositRequest(@NotNull @Size(min = 1, max = MAX_ALLOCATIONS) List<@NotNull @Positive Long> paymentIds,
			@NotNull @Positive Long treasuryAccountId) {
	}

	/** @param treasuryAccountId a cheque / traite PAID (OUT): the BANK / CCP account debited, if not set yet */
	public record ClearRequest(@Positive Long treasuryAccountId) {
	}

	// ---------- answers ----------

	/** @param allocated allocations of this payment (they count only while the payment counts) */
	public record ListItem(long id, String direction, String status, String number, LocalDate paymentDate,
			String method, BigDecimal amount, String currency, long partnerId, String partnerCode,
			String partnerName, Long treasuryAccountId, String instrumentNumber, LocalDate instrumentDueDate,
			String instrumentStatus, BigDecimal allocated, BigDecimal unallocated, Instant createdAt) {
	}

	/**
	 * @param counts      VALIDATED and not BOUNCED: it lowers the partner's debt (a refund: raises it)
	 * @param refund      a refund (OUT to a customer / IN from a supplier, prompt 24)
	 * @param refunded    counting refunds that paid back part of this payment's advance
	 * @param unallocated amount - allocations - refunded: the advance (an "avance" of the partner)
	 * @param movements   the treasury movements of this payment (and their reversals)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Detail(long id, String direction, String status, String number, LocalDate paymentDate,
			String method, BigDecimal amount, String currency, Partner partner, AccountRef treasuryAccount,
			Instrument instrument, List<Allocation> allocations, BigDecimal allocated, BigDecimal unallocated,
			boolean counts, List<MovementRef> movements, String notes, Instant validatedAt, Long validatedBy,
			Instant cancelledAt, Long cancelledBy, String cancelReason, Instant createdAt, Instant updatedAt,
			long version, boolean refund, BigDecimal refunded) {
	}

	/** @param type CUSTOMER or SUPPLIER */
	public record Partner(String type, long id, String code, String name) {
	}

	public record AccountRef(long id, String code, String name, String kind) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Instrument(String number, String bank, LocalDate dueDate, String drawerName, String status,
			Instant depositedAt, Instant clearedAt, Instant bouncedAt, String bounceReason) {
	}

	/** @param targetType INVOICE, OPENING_BALANCE; for a refund CREDIT_NOTE or ADVANCE (refundedPaymentId) */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Allocation(long id, String targetType, Long invoiceId, Long openingBalanceId, Long creditNoteId,
			Long refundedPaymentId, String number, String supplierInvoiceNumber, LocalDate docDate, LocalDate dueDate,
			BigDecimal amount) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record MovementRef(long id, long accountId, String kind, BigDecimal amount, Instant movementDate,
			Long cashSessionId, Long reversalOfMovementId) {
	}

	/**
	 * Something of the partner still to pay, oldest due first (the order of "auto-allocate").
	 *
	 * @param type      INVOICE or OPENING_BALANCE (its "due date" = its balance date); refund items (GET
	 *                  /refund-items): CREDIT_NOTE or ADVANCE (a payment), {@code paid} = already used / refunded
	 * @param remaining total - credited - paid (refund items: what can still be refunded)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record OpenItem(String type, long id, String number, String supplierInvoiceNumber, LocalDate docDate,
			LocalDate dueDate, BigDecimal total, BigDecimal credited, BigDecimal paid, BigDecimal remaining) {
	}

	/**
	 * GET /open-items: what a customer (IN) / supplier (OUT) still has to pay, and its advances.
	 *
	 * @param advances unallocated part of its counting payments
	 */
	public record OpenItems(String partnerType, long partnerId, List<OpenItem> items, BigDecimal totalRemaining,
			BigDecimal advances) {
	}

	/** One cheque / traite of the portfolio lists. */
	public record InstrumentItem(long id, String direction, String number, String method, LocalDate paymentDate,
			BigDecimal amount, long partnerId, String partnerName, String instrumentNumber, String instrumentBank,
			LocalDate instrumentDueDate, String drawerName, String instrumentStatus, Long treasuryAccountId,
			Instant depositedAt, Instant clearedAt, Instant bouncedAt) {
	}

}
