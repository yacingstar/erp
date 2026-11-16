package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.totals.DocumentTotals;

/**
 * A sales document (BLUEPRINT Group 3): PROFORMA, DELIVERY (bon de livraison), INVOICE or CREDIT_NOTE, told apart by
 * {@code docType}. DRAFT → VALIDATED → CANCELLED (proformas and deliveries only).
 * <p>
 * The customer_* columns and price_level_id are NOT NULL in the table, so they are filled at every draft save and
 * taken again (the real "snapshot") at validation. Totals are always computed by {@link DocumentTotals}.
 */
@Entity
@Table(name = "sales_document")
public class SalesDocument extends CompanyScopedEntity {

	static final String PROFORMA = "PROFORMA";

	static final String DELIVERY = "DELIVERY";

	static final String INVOICE = "INVOICE";

	static final String CREDIT_NOTE = "CREDIT_NOTE";

	static final String DRAFT = "DRAFT";

	static final String VALIDATED = "VALIDATED";

	static final String CANCELLED = "CANCELLED";

	static final String CASH = "CASH";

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

	@Column(name = "customer_id", nullable = false)
	private long customerId;

	@Column(name = "price_level_id", nullable = false)
	private long priceLevelId;

	@Column(name = "customer_name", nullable = false)
	private String customerName;

	@Column(name = "customer_address")
	private String customerAddress;

	@Column(name = "customer_wilaya")
	private String customerWilaya;

	@Column(name = "customer_rc")
	private String customerRc;

	@Column(name = "customer_nif")
	private String customerNif;

	@Column(name = "customer_nis")
	private String customerNis;

	@Column(name = "customer_ai")
	private String customerAi;

	@Column(name = "customer_tax_regime", nullable = false)
	private String customerTaxRegime;

	@Column(name = "customer_tva_exempt", nullable = false)
	private boolean customerTvaExempt;

	/** OUR company's regime (NORMAL / IFU), copied at validation; null on a draft (it follows the current one). */
	@Column(name = "company_tax_regime")
	private String companyTaxRegime;

	@Column(name = "moves_stock", nullable = false)
	private boolean movesStock;

	@Column(name = "is_counter_sale", nullable = false, updatable = false)
	private boolean counterSale;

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

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every save, validation, cancellation. */
	@Column(name = "version", nullable = false)
	private long version;

	protected SalesDocument() {
	}

	SalesDocument(CompanyScope scope, String docType, boolean counterSale) {
		super(scope);
		this.docType = docType;
		this.counterSale = counterSale;
	}

	/** The editable header of a draft. */
	void change(LocalDate docDate, LocalDate dueDate, long depotId, String paymentMethod, BigDecimal globalDiscountPct,
			Long sourceDocumentId, boolean movesStock, String notes) {
		this.docDate = docDate;
		this.dueDate = dueDate;
		this.depotId = depotId;
		this.paymentMethod = paymentMethod;
		this.globalDiscountPct = globalDiscountPct;
		this.sourceDocumentId = sourceDocumentId;
		this.movesStock = movesStock;
		this.notes = notes;
	}

	/** Copies the customer's current data (name, address, fiscal ids, tax regime, exemption, price level). */
	void snapshot(CustomerInfo customer) {
		this.customerId = customer.id();
		this.priceLevelId = customer.priceLevelId();
		this.customerName = customer.name();
		this.customerAddress = customer.address();
		this.customerWilaya = customer.wilaya();
		this.customerRc = customer.rc();
		this.customerNif = customer.nif();
		this.customerNis = customer.nis();
		this.customerAi = customer.ai();
		this.customerTaxRegime = customer.taxRegime();
		this.customerTvaExempt = customer.tvaExempt();
	}

	/** Copies our company's current tax regime (at validation, before the totals). */
	void companyTaxRegime(String regime) {
		this.companyTaxRegime = regime;
	}

	void totals(DocumentTotals.Result result) {
		this.subtotalHt = result.subtotalHt();
		this.globalDiscountAmount = result.globalDiscountAmount();
		this.totalHt = result.totalHt();
		this.totalTva = result.totalTva();
		this.stampDuty = result.stampDuty();
		this.totalTtc = result.totalTtc();
	}

	void globalDiscountPct(BigDecimal pct) {
		this.globalDiscountPct = pct;
	}

	/** A PUT saved the draft (header and / or lines): the version goes up even if only the lines changed. */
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

	/** An invoice paid in cash: the only document with a stamp duty (BLUEPRINT Group 3). */
	boolean isCashInvoice() {
		return INVOICE.equals(docType) && CASH.equals(paymentMethod);
	}

	/** The customer pays no TVA: exempt, or under the IFU regime (the company's regime is the other case). */
	boolean customerPaysNoTva() {
		return customerTvaExempt || "IFU".equals(customerTaxRegime);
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

	long getCustomerId() {
		return customerId;
	}

	long getPriceLevelId() {
		return priceLevelId;
	}

	String getCustomerName() {
		return customerName;
	}

	String getCustomerAddress() {
		return customerAddress;
	}

	String getCustomerWilaya() {
		return customerWilaya;
	}

	String getCustomerRc() {
		return customerRc;
	}

	String getCustomerNif() {
		return customerNif;
	}

	String getCustomerNis() {
		return customerNis;
	}

	String getCustomerAi() {
		return customerAi;
	}

	String getCustomerTaxRegime() {
		return customerTaxRegime;
	}

	boolean isCustomerTvaExempt() {
		return customerTvaExempt;
	}

	String getCompanyTaxRegime() {
		return companyTaxRegime;
	}

	boolean isMovesStock() {
		return movesStock;
	}

	boolean isCounterSale() {
		return counterSale;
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

	long getVersion() {
		return version;
	}

}
