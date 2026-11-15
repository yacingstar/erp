package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/treasury. Amounts in the account currency (DZD in v1). */
public final class TreasuryDto {

	private TreasuryDto() {
	}

	/**
	 * Create / update a treasury account (PUT = the whole account).
	 *
	 * @param kind    CASH, BANK or CCP; can't change after creation
	 * @param depotId CASH: required (the depot of the cash box); BANK / CCP: optional
	 */
	public record AccountRequest(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String name, @NotNull @Pattern(regexp = "CASH|BANK|CCP") String kind,
			@Positive Long depotId, @Size(max = FieldLimits.NAME) String bankName,
			@Size(max = FieldLimits.CODE) String accountNumber) {

		public AccountRequest {
			code = Inputs.clean(code);
			name = Inputs.clean(name);
			bankName = Inputs.clean(bankName);
			accountNumber = Inputs.clean(accountNumber);
		}

	}

	/**
	 * @param balance       sum of the account's movements (never stored)
	 * @param openSessionId CASH: the open cash session, else absent
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Account(long id, String code, String name, String kind, Long depotId, String depotCode,
			String bankName, String accountNumber, String currency, boolean active, BigDecimal balance,
			Long openSessionId, Instant createdAt, Instant updatedAt) {
	}

	/**
	 * An expense or another in / out movement on one account (a cash box: in its open session).
	 *
	 * @param kind   EXPENSE, OTHER_IN or OTHER_OUT
	 * @param amount always positive (the kind gives the direction)
	 * @param label  what it is ("Loyer", "Carburant"...): required for an EXPENSE
	 */
	public record MovementRequest(@NotNull @Positive Long accountId,
			@NotNull @Pattern(regexp = "EXPENSE|OTHER_IN|OTHER_OUT") String kind,
			@NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
			@Size(max = FieldLimits.TEXT) String label) {

		public MovementRequest {
			label = Inputs.clean(label);
		}

	}

	/** Money moved between two of our accounts (e.g. caisse → banque): two linked movements. */
	public record TransferRequest(@NotNull @Positive Long fromAccountId, @NotNull @Positive Long toAccountId,
			@NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
			@Size(max = FieldLimits.TEXT) String label) {

		public TransferRequest {
			label = Inputs.clean(label);
		}

	}

	/**
	 * @param reversed   true when this movement has been cancelled (its reversal row exists)
	 * @param adjustment OPENING / CLOSING for the "Écart de caisse" of a cash session, else absent
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Movement(long id, long accountId, String accountCode, Instant movementDate, String kind,
			BigDecimal amount, String label, Long paymentId, String paymentNumber, Long cashSessionId,
			Long reversalOfMovementId, Long transferCounterpartId, Long createdBy, boolean reversed,
			String adjustment) {
	}

	/** Cancel an expense / other movement / transfer: the reason is required. */
	public record CancelRequest(@NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public CancelRequest {
			reason = Inputs.clean(reason);
		}

	}

	/** A cancelled movement: the reversal rows written (two for a transfer: one per leg). */
	public record Cancelled(List<Movement> reversals) {
	}

	/** The two legs of a transfer: {@code out} on the source account, {@code in} on the target (linked to out). */
	public record Transfer(Movement out, Movement in) {
	}

	/**
	 * @param openingAmount the cash found in the box; null = the box balance (the amount proposed). Another amount than
	 *                      the balance writes an "Écart de caisse (ouverture)" movement
	 */
	public record OpenSessionRequest(@NotNull @Positive Long accountId,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal openingAmount,
			@Size(max = FieldLimits.NOTES) String notes) {

		public OpenSessionRequest {
			notes = Inputs.clean(notes);
		}

	}

	public record CloseSessionRequest(@NotNull @DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal countedAmount,
			@Size(max = FieldLimits.NOTES) String notes) {

		public CloseSessionRequest {
			notes = Inputs.clean(notes);
		}

	}

	/**
	 * A cash session. While OPEN, {@code expectedAmount} is "so far" (opening + the session's movements up to now);
	 * once CLOSED it is the frozen value and {@code difference} = counted - expected (computed by the database).
	 * {@code openingAdjustment} / {@code closingAdjustment}: the "Écart de caisse" movements written (signed), if any.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Session(long id, long accountId, String accountCode, String accountName, Long depotId,
			String status, Instant openedAt, Long openedBy, BigDecimal openingAmount, BigDecimal expectedAmount,
			Instant closedAt, Long closedBy, BigDecimal countedAmount, BigDecimal difference, String notes,
			BigDecimal openingAdjustment, BigDecimal closingAdjustment) {
	}

	/**
	 * The session report: its movements by kind, and the counter sales paid in this session.
	 *
	 * @param movementsTotal sum of the session's movements (signed), without the cash adjustments
	 * @param movements      every movement of the session, the cash adjustments included (flagged)
	 * @param cashSales      payments IN of counter-sale invoices made in this session (count, total)
	 */
	public record SessionReport(Session session, List<KindTotal> byKind, BigDecimal movementsTotal,
			CountTotal cashSales, List<Movement> movements) {
	}

	public record KindTotal(String kind, long count, BigDecimal total) {
	}

	public record CountTotal(long count, BigDecimal total) {
	}

	/**
	 * A cash box a cashier can work on: its balance (= the cash in it, the amount proposed to open) and its open
	 * session (if any).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record CashAccount(long id, String code, String name, long depotId, String depotCode, BigDecimal balance,
			Session openSession) {
	}

	/**
	 * An active BANK / CCP account the counter screen may offer for a CARD / TRANSFER sale: only what the choice
	 * needs (no balance, no kind detail), so it can be shown to a cashier who has sales.counter but not treasury.view.
	 */
	public record CounterBankAccount(long id, String code, String name) {
	}

}
