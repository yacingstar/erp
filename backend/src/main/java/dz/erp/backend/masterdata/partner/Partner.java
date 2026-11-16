package dz.erp.backend.masterdata.partner;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * Columns shared by the customer and supplier tables (two separate tables, BLUEPRINT Group 2). Only the Java mapping
 * is shared, not the data.
 * <p>
 * {@code email} is CITEXT in the database (case-insensitive): {@code columnDefinition} tells Hibernate's schema
 * validation which type to expect.
 */
@MappedSuperclass
public abstract class Partner extends ArchivableEntity {

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "contact_name")
	private String contactName;

	@Column(name = "address")
	private String address;

	@Column(name = "wilaya")
	private String wilaya;

	@Column(name = "commune")
	private String commune;

	@Column(name = "phone")
	private String phone;

	@Column(name = "phone2")
	private String phone2;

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

	@Column(name = "payment_terms_days", nullable = false)
	private int paymentTermsDays;

	@Column(name = "notes")
	private String notes;

	/** Optimistic locking (V22, {@code shared.persistence.Versions}): +1 at every save of the form / import. */
	@Column(name = "version", nullable = false)
	private long version;

	protected Partner() {
	}

	protected Partner(CompanyScope scope, PartnerFields fields) {
		super(scope);
		applyFields(fields);
	}

	protected final void applyFields(PartnerFields f) {
		this.version++;
		this.code = f.code();
		this.name = f.name();
		this.contactName = f.contactName();
		this.address = f.address();
		this.wilaya = f.wilaya();
		this.commune = f.commune();
		this.phone = f.phone();
		this.phone2 = f.phone2();
		this.email = f.email();
		this.rc = f.rc();
		this.nif = f.nif();
		this.nis = f.nis();
		this.ai = f.ai();
		this.paymentTermsDays = f.paymentTermsDays();
		this.notes = f.notes();
	}

	public PartnerFields fields() {
		return new PartnerFields(code, name, contactName, address, wilaya, commune, phone, phone2, email, rc, nif, nis,
				ai, paymentTermsDays, notes);
	}

	public long getVersion() {
		return version;
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public String getPhone() {
		return phone;
	}

	public String getWilaya() {
		return wilaya;
	}

}
