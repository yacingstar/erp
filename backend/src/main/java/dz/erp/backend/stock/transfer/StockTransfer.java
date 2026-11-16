package dz.erp.backend.stock.transfer;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * A transfer of goods from one depot to another, in one step (BLUEPRINT Group 5): DRAFT → VALIDATED (number +
 * TRANSFER_OUT / TRANSFER_IN moves) → CANCELLED (reversal moves, reason required). No amounts, no currency.
 */
@Entity
@Table(name = "stock_transfer")
public class StockTransfer extends CompanyScopedEntity {

	static final String DRAFT = "DRAFT";

	static final String VALIDATED = "VALIDATED";

	static final String CANCELLED = "CANCELLED";

	@Column(name = "status", nullable = false)
	private String status = DRAFT;

	@Column(name = "number")
	private String number;

	@Column(name = "doc_date", nullable = false)
	private LocalDate docDate;

	@Column(name = "from_depot_id", nullable = false)
	private long fromDepotId;

	@Column(name = "to_depot_id", nullable = false)
	private long toDepotId;

	@Column(name = "notes")
	private String notes;

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every save, validation, cancellation. */
	@Column(name = "version", nullable = false)
	private long version;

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

	protected StockTransfer() {
	}

	StockTransfer(CompanyScope scope) {
		super(scope);
	}

	void change(LocalDate docDate, long fromDepotId, long toDepotId, String notes) {
		this.docDate = docDate;
		this.fromDepotId = fromDepotId;
		this.toDepotId = toDepotId;
		this.notes = notes;
	}

	/** A PUT saved the draft: the version goes up even if only the lines changed. */
	void touch() {
		this.version++;
	}

	long getVersion() {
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

	boolean isDraft() {
		return DRAFT.equals(status);
	}

	String getStatus() {
		return status;
	}

	String getNumber() {
		return number;
	}

	LocalDate getDocDate() {
		return docDate;
	}

	long getFromDepotId() {
		return fromDepotId;
	}

	long getToDepotId() {
		return toDepotId;
	}

	String getNotes() {
		return notes;
	}

	Instant getValidatedAt() {
		return validatedAt;
	}

	Long getValidatedBy() {
		return validatedBy;
	}

	Instant getCancelledAt() {
		return cancelledAt;
	}

	Long getCancelledBy() {
		return cancelledBy;
	}

	String getCancelReason() {
		return cancelReason;
	}

}
