package dz.erp.backend.stock.count;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * A stock count of one depot (BLUEPRINT Group 5): {@code INITIAL} (opening stock with its costs) or {@code COUNT}
 * (periodic count). DRAFT → VALIDATED only: a wrong count is corrected by a new count, never cancelled.
 */
@Entity
@Table(name = "inventory_count")
public class InventoryCount extends CompanyScopedEntity {

	static final String INITIAL = "INITIAL";

	static final String COUNT = "COUNT";

	static final String DRAFT = "DRAFT";

	static final String VALIDATED = "VALIDATED";

	@Column(name = "kind", nullable = false)
	private String kind;

	@Column(name = "status", nullable = false)
	private String status = DRAFT;

	@Column(name = "number")
	private String number;

	@Column(name = "doc_date", nullable = false)
	private LocalDate docDate;

	@Column(name = "depot_id", nullable = false)
	private long depotId;

	@Column(name = "notes")
	private String notes;

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every save, validation, cancellation. */
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "validated_at")
	private Instant validatedAt;

	@Column(name = "validated_by")
	private Long validatedBy;

	protected InventoryCount() {
	}

	InventoryCount(CompanyScope scope) {
		super(scope);
	}

	void change(String kind, LocalDate docDate, long depotId, String notes) {
		this.kind = kind;
		this.docDate = docDate;
		this.depotId = depotId;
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

	boolean isDraft() {
		return DRAFT.equals(status);
	}

	boolean isInitial() {
		return INITIAL.equals(kind);
	}

	String getKind() {
		return kind;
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

	long getDepotId() {
		return depotId;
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

}
