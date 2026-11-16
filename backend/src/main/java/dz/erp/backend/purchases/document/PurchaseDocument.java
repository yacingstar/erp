package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.masterdata.SupplierDirectory.SupplierInfo;
import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.totals.DocumentTotals;

/**
 * A purchase document (BLUEPRINT Group 4): ORDER, RECEIPT, INVOICE or CREDIT_NOTE, told apart by {@code docType}.
 * DRAFT → VALIDATED → CANCELLED (orders and receptions only).
 * <p>
 * The supplier_* columns and company_tax_regime are NOT NULL in the table, so they are filled at every draft save
 * and taken again (the real "snapshot") at validation. Totals are always computed by {@link DocumentTotals}.
 */
@Entity
@Table(name = "purchase_document")
public class PurchaseDocument extends CompanyScopedEntity {

	static final String ORDER = "ORDER";

	static final String RECEIPT = "RECEIPT";

	static final String INVOICE = "INVOICE";

	static final String CREDIT_NOTE = "CREDIT_NOTE";

	static final String DRAFT = "DRAFT";

	static final String VALIDATED = "VALIDATED";

	static final String CANCELLED = "CANCELLED";

	@Column(name = "doc_type", nullable = false, updatable = false)
	private String docType;

	@Column(name = "status", nullable = false)
	private String status = DRAFT;

	@Column(name = "number")
	private String number;

	@Column(name = "doc_date", nullable = false)
	private LocalDate docDate;

	@Column(name = "due_date")
	private LocalDate dueDate;

	/** CHAR(3), database default 'DZD' (v1: DZD only). */
	@Generated
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", length = 3, insertable = false, updatable = false)
	private String currency;

	@Column(name = "depot_id", nullable = false)
	private long depotId;

	@Column(name = "supplier_id", nullable = false)
	private long supplierId;

	@Column(name = "supplier_name", nullable = false)
	private String supplierName;

	@Column(name = "supplier_address")
	private String supplierAddress;

	@Column(name = "supplier_wilaya")
	private String supplierWilaya;

	@Column(name = "supplier_rc")
	private String supplierRc;

	@Column(name = "supplier_nif")
	private String supplierNif;

	@Column(name = "supplier_nis")
	private String supplierNis;

	@Column(name = "supplier_ai")
	private String supplierAi;

	@Column(name = "company_tax_regime", nullable = false)
	private String companyTaxRegime;

	@Column(name = "supplier_invoice_number")
	private String supplierInvoiceNumber;

	@Column(name = "supplier_invoice_date")
	private LocalDate supplierInvoiceDate;

	@Column(name = "moves_stock", nullable = false)
	private boolean movesStock;

	@Column(name = "payment_method")
	private String paymentMethod;

	@Column(name = "global_discount_pct", nullable = false, precision = 5, scale = 2)
	private BigDecimal globalDiscountPct = BigDecimal.ZERO;

	@Column(name = "subtotal_ht", nullable = false, precision = 18, scale = 2)
	private BigDecimal subtotalHt = BigDecimal.ZERO;

	@Column(name = "global_discount_amount", nullable = false, precision = 18, scale = 2)
	private BigDecimal globalDiscountAmount = BigDecimal.ZERO;

	@Column(name = "total_ht", nullable = false, precision = 18, scale = 2)
	private BigDecimal totalHt = BigDecimal.ZERO;

	@Column(name = "total_tva", nullable = false, precision = 18, scale = 2)
	private BigDecimal totalTva = BigDecimal.ZERO;

	@Column(name = "stamp_duty", nullable = false, precision = 18, scale = 2)
	private BigDecimal stampDuty = BigDecimal.ZERO;

	@Column(name = "landed_cost_total", nullable = false, precision = 18, scale = 2)
	private BigDecimal landedCostTotal = BigDecimal.ZERO;

	@Column(name = "total_ttc", nullable = false, precision = 18, scale = 2)
	private BigDecimal totalTtc = BigDecimal.ZERO;

	@Column(name = "source_document_id")
	private Long sourceDocumentId;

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

	/** ORDER: remaining quantity closed ("soldée", V22); null = open. */
	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "closed_by")
	private Long closedBy;

	@Column(name = "close_reason")
	private String closeReason;

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every save, validation, cancel, close. */
	@Column(name = "version", nullable = false)
	private long version;

	protected PurchaseDocument() {
	}

	PurchaseDocument(CompanyScope scope, String docType) {
		super(scope);
		this.docType = docType;
	}

	/** The editable header of a draft. */
	void change(LocalDate docDate, LocalDate dueDate, long depotId, String paymentMethod,
			String supplierInvoiceNumber, LocalDate supplierInvoiceDate, BigDecimal globalDiscountPct,
			BigDecimal stampDuty, Long sourceDocumentId, boolean movesStock, String notes) {
		this.docDate = docDate;
		this.dueDate = dueDate;
		this.depotId = depotId;
		this.paymentMethod = paymentMethod;
		this.supplierInvoiceNumber = supplierInvoiceNumber;
		this.supplierInvoiceDate = supplierInvoiceDate;
		this.globalDiscountPct = globalDiscountPct;
		this.stampDuty = stampDuty;
		this.sourceDocumentId = sourceDocumentId;
		this.movesStock = movesStock;
		this.notes = notes;
	}

	/** Copies the supplier's current data and our tax regime onto the document. */
	void snapshot(SupplierInfo supplier, String companyTaxRegime) {
		this.supplierId = supplier.id();
		this.supplierName = supplier.name();
		this.supplierAddress = supplier.address();
		this.supplierWilaya = supplier.wilaya();
		this.supplierRc = supplier.rc();
		this.supplierNif = supplier.nif();
		this.supplierNis = supplier.nis();
		this.supplierAi = supplier.ai();
		this.companyTaxRegime = companyTaxRegime;
	}

	void totals(DocumentTotals.Result result, BigDecimal landedCostTotal) {
		this.subtotalHt = result.subtotalHt();
		this.globalDiscountAmount = result.globalDiscountAmount();
		this.totalHt = result.totalHt();
		this.totalTva = result.totalTva();
		this.stampDuty = result.stampDuty();
		this.totalTtc = result.totalTtc();
		this.landedCostTotal = landedCostTotal;
	}

	/** The draft was saved (header, lines or landed costs): the version goes up. */
	void touch() {
		this.version++;
	}

	void validate(String number, Long userId) {
		this.version++;
		this.status = VALIDATED;
		this.number = number;
		this.validatedAt = Instant.now();
		this.validatedBy = userId;
	}

	/** ORDER: the quantity not received yet will never come (V22). */
	void close(String reason, Long userId) {
		this.version++;
		this.closeReason = reason;
		this.closedAt = Instant.now();
		this.closedBy = userId;
	}

	boolean isClosed() {
		return closedAt != null;
	}

	Instant getClosedAt() {
		return closedAt;
	}

	Long getClosedBy() {
		return closedBy;
	}

	String getCloseReason() {
		return closeReason;
	}

	long getVersion() {
		return version;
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

	boolean isValidated() {
		return VALIDATED.equals(status);
	}

	boolean is(String type) {
		return docType.equals(type);
	}

	/** Landed costs are only allowed on documents whose goods enter the stock (BLUEPRINT Group 4). */
	boolean allowsLandedCosts() {
		return movesStock && (RECEIPT.equals(docType) || INVOICE.equals(docType));
	}

	String getDocType() {
		return docType;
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

	LocalDate getDueDate() {
		return dueDate;
	}

	String getCurrency() {
		return currency;
	}

	long getDepotId() {
		return depotId;
	}

	long getSupplierId() {
		return supplierId;
	}

	String getSupplierName() {
		return supplierName;
	}

	String getSupplierAddress() {
		return supplierAddress;
	}

	String getSupplierWilaya() {
		return supplierWilaya;
	}

	String getSupplierRc() {
		return supplierRc;
	}

	String getSupplierNif() {
		return supplierNif;
	}

	String getSupplierNis() {
		return supplierNis;
	}

	String getSupplierAi() {
		return supplierAi;
	}

	String getCompanyTaxRegime() {
		return companyTaxRegime;
	}

	String getSupplierInvoiceNumber() {
		return supplierInvoiceNumber;
	}

	LocalDate getSupplierInvoiceDate() {
		return supplierInvoiceDate;
	}

	boolean isMovesStock() {
		return movesStock;
	}

	String getPaymentMethod() {
		return paymentMethod;
	}

	BigDecimal getGlobalDiscountPct() {
		return globalDiscountPct;
	}

	BigDecimal getSubtotalHt() {
		return subtotalHt;
	}

	BigDecimal getGlobalDiscountAmount() {
		return globalDiscountAmount;
	}

	BigDecimal getTotalHt() {
		return totalHt;
	}

	BigDecimal getTotalTva() {
		return totalTva;
	}

	BigDecimal getStampDuty() {
		return stampDuty;
	}

	BigDecimal getLandedCostTotal() {
		return landedCostTotal;
	}

	BigDecimal getTotalTtc() {
		return totalTtc;
	}

	Long getSourceDocumentId() {
		return sourceDocumentId;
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

	String getNotes() {
		return notes;
	}

}
