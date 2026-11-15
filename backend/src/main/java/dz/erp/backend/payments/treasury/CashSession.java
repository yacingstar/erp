package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * A cashier's session on a cash box (BLUEPRINT Group 6): opened with the cash found in the box, closed with the amount
 * counted. {@code expected_amount} is frozen at closing (opening amount + the session's movements);
 * {@code difference} = counted - expected is computed by the database (GENERATED column, never written here).
 */
@Entity
@Table(name = "cash_session")
public class CashSession extends CompanyScopedEntity {

	static final String OPEN = "OPEN";

	static final String CLOSED = "CLOSED";

	@Column(name = "treasury_account_id", nullable = false, updatable = false)
	private long treasuryAccountId;

	@Column(name = "status", nullable = false)
	private String status = OPEN;

	@Column(name = "opened_at", nullable = false, updatable = false)
	private Instant openedAt;

	@Column(name = "opened_by", updatable = false)
	private Long openedBy;

	@Column(name = "opening_amount", nullable = false, updatable = false, precision = 18, scale = 2)
	private BigDecimal openingAmount;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "closed_by")
	private Long closedBy;

	@Column(name = "expected_amount", precision = 18, scale = 2)
	private BigDecimal expectedAmount;

	@Column(name = "counted_amount", precision = 18, scale = 2)
	private BigDecimal countedAmount;

	/** counted - expected, computed by PostgreSQL; read back with a refresh after closing. */
	@Column(name = "difference", insertable = false, updatable = false, precision = 18, scale = 2)
	private BigDecimal difference;

	@Column(name = "notes")
	private String notes;

	/** "Écart de caisse (ouverture)" movement (V17), or null: not part of the expected amount. */
	@Column(name = "opening_movement_id")
	private Long openingMovementId;

	/** "Écart de caisse (clôture)" movement (V17) = the difference, or null. */
	@Column(name = "closing_movement_id")
	private Long closingMovementId;

	protected CashSession() {
	}

	void openingAdjustment(long movementId) {
		this.openingMovementId = movementId;
	}

	void closingAdjustment(long movementId) {
		this.closingMovementId = movementId;
	}

	public Long getOpeningMovementId() {
		return openingMovementId;
	}

	public Long getClosingMovementId() {
		return closingMovementId;
	}

	CashSession(CompanyScope scope, long treasuryAccountId, BigDecimal openingAmount, Long userId, String notes) {
		super(scope);
		this.treasuryAccountId = treasuryAccountId;
		this.openingAmount = openingAmount;
		this.openedAt = Instant.now();
		this.openedBy = userId;
		this.notes = notes;
	}

	void close(BigDecimal expected, BigDecimal counted, Long userId, String notes) {
		this.status = CLOSED;
		this.expectedAmount = expected;
		this.countedAmount = counted;
		this.closedAt = Instant.now();
		this.closedBy = userId;
		if (notes != null) {
			this.notes = this.notes == null ? notes : this.notes + "\n" + notes;
		}
	}

	boolean isOpen() {
		return OPEN.equals(status);
	}

	public long getTreasuryAccountId() {
		return treasuryAccountId;
	}

	public String getStatus() {
		return status;
	}

	public Instant getOpenedAt() {
		return openedAt;
	}

	public Long getOpenedBy() {
		return openedBy;
	}

	public BigDecimal getOpeningAmount() {
		return openingAmount;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public Long getClosedBy() {
		return closedBy;
	}

	public BigDecimal getExpectedAmount() {
		return expectedAmount;
	}

	public BigDecimal getCountedAmount() {
		return countedAmount;
	}

	public BigDecimal getDifference() {
		return difference;
	}

	public String getNotes() {
		return notes;
	}

}
