package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * A payment (BLUEPRINT Group 6): money received from a customer ({@code IN}) or paid to a supplier ({@code OUT}).
 * DRAFT → VALIDATED (gapless number RC- / DC-) → CANCELLED (reason). Cheques and traites also have an
 * {@code instrument_status}: IN_HAND → DEPOSITED → CLEARED, or BOUNCED.
 * <p>
 * A payment COUNTS (lowers the debt, its allocations pay invoices) while VALIDATED and not BOUNCED — also a cheque still
 * in hand. Nothing is ever stored about balances: cancel / bounce simply stop it from counting.
 */
@Entity
@Table(name = "payment")
public class Payment extends CompanyScopedEntity {

	static final String IN = "IN";

	static final String OUT = "OUT";

	static final String DRAFT = "DRAFT";

	static final String VALIDATED = "VALIDATED";

	static final String CANCELLED = "CANCELLED";

	static final String CASH = "CASH";

	static final String CHEQUE = "CHEQUE";

	static final String TRAITE = "TRAITE";

	static final String TRANSFER = "TRANSFER";

	static final String CARD = "CARD";

	static final String IN_HAND = "IN_HAND";

	static final String DEPOSITED = "DEPOSITED";

	static final String CLEARED = "CLEARED";

	static final String BOUNCED = "BOUNCED";

	@Column(name = "direction", nullable = false, updatable = false)
	private String direction;

	@Column(name = "customer_id", updatable = false)
	private Long customerId;

	@Column(name = "supplier_id", updatable = false)
	private Long supplierId;

	@Column(name = "number")
	private String number;

	@Column(name = "status", nullable = false)
	private String status = DRAFT;

	@Column(name = "payment_date", nullable = false)
	private LocalDate paymentDate;

	@Column(name = "method", nullable = false)
	private String method;

	@Column(name = "amount", nullable = false, precision = 18, scale = 2)
	private BigDecimal amount;

	@Generated
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", length = 3, insertable = false, updatable = false)
	private String currency;

	@Column(name = "treasury_account_id")
	private Long treasuryAccountId;

	@Column(name = "instrument_number")
	private String instrumentNumber;

	@Column(name = "instrument_bank")
	private String instrumentBank;

	@Column(name = "instrument_due_date")
	private LocalDate instrumentDueDate;

	@Column(name = "drawer_name")
	private String drawerName;

	@Column(name = "instrument_status")
	private String instrumentStatus;

	@Column(name = "deposited_at")
	private Instant depositedAt;

	@Column(name = "deposited_by")
	private Long depositedBy;

	@Column(name = "cleared_at")
	private Instant clearedAt;

	@Column(name = "cleared_by")
	private Long clearedBy;

	@Column(name = "bounced_at")
	private Instant bouncedAt;

	@Column(name = "bounce_reason")
	private String bounceReason;

	@Column(name = "validated_at")
	private Instant validatedAt;

	@Column(name = "validated_by")
	private Long validatedBy;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Column(name = "cancelled_by")
	private Long cancelledBy;

	@Column(name = "cancel_reason")
	private String cancelReason;

	@Column(name = "notes")
	private String notes;

	// partner snapshot (V17): copied at validation, printed on the receipt, never changed afterwards
	@Column(name = "partner_name")
	private String partnerName;

	@Column(name = "partner_address")
	private String partnerAddress;

	@Column(name = "partner_wilaya")
	private String partnerWilaya;

	@Column(name = "partner_rc")
	private String partnerRc;

	@Column(name = "partner_nif")
	private String partnerNif;

	@Column(name = "partner_nis")
	private String partnerNis;

	@Column(name = "partner_ai")
	private String partnerAi;

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every change of the row. */
	@Column(name = "version", nullable = false)
	private long version;

	/** The customer / supplier data printed on the receipt, as it was at validation. */
	record PartnerSnapshot(String name, String address, String wilaya, String rc, String nif, String nis, String ai) {
	}

	protected Payment() {
	}

	void snapshot(PartnerSnapshot s) {
		this.partnerName = s.name();
		this.partnerAddress = s.address();
		this.partnerWilaya = s.wilaya();
		this.partnerRc = s.rc();
		this.partnerNif = s.nif();
		this.partnerNis = s.nis();
		this.partnerAi = s.ai();
	}

	/** The snapshot taken at validation, or empty (a draft). */
	java.util.Optional<PartnerSnapshot> partnerSnapshot() {
		return partnerName == null ? java.util.Optional.empty()
				: java.util.Optional.of(new PartnerSnapshot(partnerName, partnerAddress, partnerWilaya, partnerRc,
						partnerNif, partnerNis, partnerAi));
	}

	Payment(CompanyScope scope, String direction, Long customerId, Long supplierId) {
		super(scope);
		this.direction = direction;
		this.customerId = customerId;
		this.supplierId = supplierId;
	}

	/** The editable fields of a draft. A cheque / traite is IN_HAND from its creation (database CHECK). */
	void change(LocalDate paymentDate, String method, BigDecimal amount, Long treasuryAccountId,
			String instrumentNumber, String instrumentBank, LocalDate instrumentDueDate, String drawerName,
			String notes) {
		this.paymentDate = paymentDate;
		this.method = method;
		this.amount = amount;
		this.treasuryAccountId = treasuryAccountId;
		boolean instrument = isInstrumentMethod(method);
		this.instrumentNumber = instrument ? instrumentNumber : null;
		this.instrumentBank = instrument ? instrumentBank : null;
		this.instrumentDueDate = instrument ? instrumentDueDate : null;
		this.drawerName = instrument ? drawerName : null;
		this.instrumentStatus = instrument ? IN_HAND : null;
		this.notes = notes;
		this.version++;
	}

	public long getVersion() {
		return version;
	}

	void validate(String number, Long userId) {
		this.version++;
		this.status = VALIDATED;
		this.number = number;
		this.validatedAt = Instant.now();
		this.validatedBy = userId;
	}

	void cancel(String reason, Long userId) {
		this.version++;
		this.status = CANCELLED;
		this.cancelReason = reason;
		this.cancelledAt = Instant.now();
		this.cancelledBy = userId;
	}

	void deposit(long bankAccountId, Long userId) {
		this.version++;
		this.instrumentStatus = DEPOSITED;
		this.treasuryAccountId = bankAccountId;
		this.depositedAt = Instant.now();
		this.depositedBy = userId;
	}

	void clear(long accountId, Long userId) {
		this.version++;
		this.instrumentStatus = CLEARED;
		this.treasuryAccountId = accountId;
		this.clearedAt = Instant.now();
		this.clearedBy = userId;
	}

	void bounce(String reason) {
		this.version++;
		this.instrumentStatus = BOUNCED;
		this.bouncedAt = Instant.now();
		this.bounceReason = reason;
	}

	static boolean isInstrumentMethod(String method) {
		return CHEQUE.equals(method) || TRAITE.equals(method);
	}

	boolean isInstrument() {
		return isInstrumentMethod(method);
	}

	boolean isIn() {
		return IN.equals(direction);
	}

	/** The partner is a customer (else a supplier). Not the same as {@link #isIn()}: a refund goes the other way. */
	boolean isCustomer() {
		return customerId != null;
	}

	/**
	 * A refund (prompt 24): money paid back to a CUSTOMER (OUT) or received back from a SUPPLIER (IN). It is
	 * allocated to a credit note or to the advance of an earlier payment, never to an invoice.
	 */
	boolean isRefund() {
		return isIn() != isCustomer();
	}

	boolean isDraft() {
		return DRAFT.equals(status);
	}

	boolean isValidated() {
		return VALIDATED.equals(status);
	}

	/** VALIDATED and not bounced: it lowers the debt and its allocations pay invoices. */
	boolean counts() {
		return isValidated() && !BOUNCED.equals(instrumentStatus);
	}

	/** CASH / TRANSFER / CARD: the money moves at validation (a cheque / traite only when CLEARED). */
	boolean movesMoneyAtValidation() {
		return !isInstrument();
	}

	public String getDirection() {
		return direction;
	}

	public Long getCustomerId() {
		return customerId;
	}

	public Long getSupplierId() {
		return supplierId;
	}

	/** The customer or the supplier of the payment. */
	long partnerId() {
		return isCustomer() ? customerId : supplierId;
	}

	public String getNumber() {
		return number;
	}

	public String getStatus() {
		return status;
	}

	public LocalDate getPaymentDate() {
		return paymentDate;
	}

	public String getMethod() {
		return method;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	public String getCurrency() {
		return currency;
	}

	public Long getTreasuryAccountId() {
		return treasuryAccountId;
	}

	public String getInstrumentNumber() {
		return instrumentNumber;
	}

	public String getInstrumentBank() {
		return instrumentBank;
	}

	public LocalDate getInstrumentDueDate() {
		return instrumentDueDate;
	}

	public String getDrawerName() {
		return drawerName;
	}

	public String getInstrumentStatus() {
		return instrumentStatus;
	}

	public Instant getDepositedAt() {
		return depositedAt;
	}

	public Instant getClearedAt() {
		return clearedAt;
	}

	public Instant getBouncedAt() {
		return bouncedAt;
	}

	public String getBounceReason() {
		return bounceReason;
	}

	public Instant getValidatedAt() {
		return validatedAt;
	}

	public Long getValidatedBy() {
		return validatedBy;
	}

	public Instant getCancelledAt() {
		return cancelledAt;
	}

	public Long getCancelledBy() {
		return cancelledBy;
	}

	public String getCancelReason() {
		return cancelReason;
	}

	public String getNotes() {
		return notes;
	}

}
