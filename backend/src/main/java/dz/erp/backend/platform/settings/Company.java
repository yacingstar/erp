package dz.erp.backend.platform.settings;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.shared.audit.AuditedEntity;

/**
 * The company (legal entity) as edited in the settings screen. It belongs to a tenant, not to a company, so it is
 * not a CompanyScopedEntity; RLS keeps it inside the tenant and the service only ever loads the CURRENT company.
 * <p>
 * Only the columns the settings edit are mapped (plus currency / active / logo_content_type, read-only). The logo
 * bytes are read and written by {@link CompanyLogoService} only (never loaded with the settings); logo_path (V1) is
 * not used (Hibernate "validate" accepts unmapped columns).
 */
@Entity
@Table(name = "company")
public class Company extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private long tenantId;

	@Column(name = "legal_name", nullable = false)
	private String legalName;

	@Column(name = "trade_name")
	private String tradeName;

	@Column(name = "legal_form")
	private String legalForm;

	@Column(name = "address")
	private String address;

	@Column(name = "wilaya")
	private String wilaya;

	@Column(name = "commune")
	private String commune;

	@Column(name = "phone")
	private String phone;

	@Column(name = "email", columnDefinition = "citext")
	private String email;

	@Column(name = "rc")
	private String rc;

	@Column(name = "nif")
	private String nif;

	@Column(name = "nis")
	private String nis;

	@Column(name = "ai")
	private String ai;

	@Column(name = "rib")
	private String rib;

	@Column(name = "bank_name")
	private String bankName;

	@Column(name = "tax_regime", nullable = false)
	private String taxRegime;

	/** FALSE (default): the stock_move trigger refuses a move that leaves a stock level below 0. */
	@Column(name = "allow_negative_stock", nullable = false)
	private boolean allowNegativeStock;

	/** Highest discount % a user without sales.price_override may give on a sales line or document (0..100). */
	@Column(name = "max_discount_pct", nullable = false, precision = 5, scale = 2)
	private BigDecimal maxDiscountPct = BigDecimal.ZERO;

	/** Default language of the printed documents: FR, AR, BILINGUAL. */
	@Column(name = "document_language", nullable = false)
	private String documentLanguage = "FR";

	/** Share capital printed on the documents; null = not printed. */
	@Column(name = "capital_social", precision = 18, scale = 2)
	private BigDecimal capitalSocial;

	/** Read-only here (written by {@link CompanyLogoService}): not null = the company has a logo. */
	@Column(name = "logo_content_type", insertable = false, updatable = false)
	private String logoContentType;

	/** CHAR(3): DZD in v1, not editable here. */
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", length = 3, insertable = false, updatable = false)
	private String currency;

	@Column(name = "active", insertable = false, updatable = false)
	private boolean active;

	/** Optimistic locking of the settings form (V22): +1 at every save of the form. */
	@Column(name = "version", nullable = false)
	private long version;

	protected Company() {
	}

	long getVersion() {
		return version;
	}

	void apply(CompanySettingsDto.Request r) {
		this.version++;
		this.legalName = r.legalName();
		this.tradeName = r.tradeName();
		this.legalForm = r.legalForm();
		this.address = r.address();
		this.wilaya = r.wilaya();
		this.commune = r.commune();
		this.phone = r.phone();
		this.email = r.email();
		this.rc = r.rc();
		this.nif = r.nif();
		this.nis = r.nis();
		this.ai = r.ai();
		this.rib = r.rib();
		this.bankName = r.bankName();
		this.taxRegime = r.taxRegime();
		this.allowNegativeStock = Boolean.TRUE.equals(r.allowNegativeStock());
		this.maxDiscountPct = r.maxDiscountPct() == null ? BigDecimal.ZERO : r.maxDiscountPct();
		this.documentLanguage = r.documentLanguage() == null ? "FR" : r.documentLanguage();
		this.capitalSocial = r.capitalSocial();
	}

	CompanySettingsDto.Response toResponse() {
		return new CompanySettingsDto.Response(id, legalName, tradeName, legalForm, address, wilaya, commune, phone,
				email, rc, nif, nis, ai, rib, bankName, taxRegime, allowNegativeStock, maxDiscountPct, documentLanguage,
				capitalSocial, logoContentType != null, currency, getUpdatedAt(), version);
	}

	public Long getId() {
		return id;
	}

}
