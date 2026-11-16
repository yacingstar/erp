package dz.erp.backend.masterdata.partner;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/masterdata/customers and /api/masterdata/suppliers. */
public final class PartnerDto {

	private PartnerDto() {
	}

	/**
	 * @param priceLevelId null = the company's default level
	 * @param creditLimit  null = no limit
	 * @param taxRegime    NORMAL (default) or IFU
	 */
	public record CustomerRequest(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String name, @Size(max = FieldLimits.NAME) String contactName,
			@Size(max = FieldLimits.TEXT) String address, @Size(max = FieldLimits.NAME) String wilaya,
			@Size(max = FieldLimits.NAME) String commune, @Size(max = FieldLimits.CODE) String phone,
			@Size(max = FieldLimits.CODE) String phone2, @Email @Size(max = FieldLimits.TEXT) String email,
			@Size(max = FieldLimits.CODE) String rc, @Size(max = FieldLimits.CODE) String nif,
			@Size(max = FieldLimits.CODE) String nis, @Size(max = FieldLimits.CODE) String ai,
			@Pattern(regexp = "NORMAL|IFU") String taxRegime, Boolean tvaExempt, @Positive Long priceLevelId,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal creditLimit,
			@PositiveOrZero @Max(3650) Integer paymentTermsDays, @Size(max = FieldLimits.NOTES) String notes,
			Long version) {

		public CustomerRequest {
			code = Inputs.clean(code);
			name = Inputs.clean(name);
			contactName = Inputs.clean(contactName);
			address = Inputs.clean(address);
			wilaya = Inputs.clean(wilaya);
			commune = Inputs.clean(commune);
			phone = Inputs.clean(phone);
			phone2 = Inputs.clean(phone2);
			email = Inputs.clean(email);
			rc = Inputs.clean(rc);
			nif = Inputs.clean(nif);
			nis = Inputs.clean(nis);
			ai = Inputs.clean(ai);
			taxRegime = Inputs.clean(taxRegime);
			notes = Inputs.clean(notes);
		}

		PartnerFields fields() {
			return new PartnerFields(code, name, contactName, address, wilaya, commune, phone, phone2, email, rc, nif,
					nis, ai, paymentTermsDays == null ? 0 : paymentTermsDays, notes);
		}

		CustomerTerms terms() {
			return new CustomerTerms(taxRegime == null ? "NORMAL" : taxRegime, Boolean.TRUE.equals(tvaExempt),
					priceLevelId, creditLimit);
		}

	}

	public record SupplierRequest(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String name, @Size(max = FieldLimits.NAME) String contactName,
			@Size(max = FieldLimits.TEXT) String address, @Size(max = FieldLimits.NAME) String wilaya,
			@Size(max = FieldLimits.NAME) String commune, @Size(max = FieldLimits.CODE) String phone,
			@Size(max = FieldLimits.CODE) String phone2, @Email @Size(max = FieldLimits.TEXT) String email,
			@Size(max = FieldLimits.CODE) String rc, @Size(max = FieldLimits.CODE) String nif,
			@Size(max = FieldLimits.CODE) String nis, @Size(max = FieldLimits.CODE) String ai,
			@PositiveOrZero @Max(3650) Integer paymentTermsDays, @Size(max = FieldLimits.NOTES) String notes,
			Long version) {

		public SupplierRequest {
			code = Inputs.clean(code);
			name = Inputs.clean(name);
			contactName = Inputs.clean(contactName);
			address = Inputs.clean(address);
			wilaya = Inputs.clean(wilaya);
			commune = Inputs.clean(commune);
			phone = Inputs.clean(phone);
			phone2 = Inputs.clean(phone2);
			email = Inputs.clean(email);
			rc = Inputs.clean(rc);
			nif = Inputs.clean(nif);
			nis = Inputs.clean(nis);
			ai = Inputs.clean(ai);
			notes = Inputs.clean(notes);
		}

		PartnerFields fields() {
			return new PartnerFields(code, name, contactName, address, wilaya, commune, phone, phone2, email, rc, nif,
					nis, ai, paymentTermsDays == null ? 0 : paymentTermsDays, notes);
		}

	}

	/** One line of the customer / supplier lists (priceLevelId and creditLimit: customers only). */
	public record ListItem(long id, String code, String name, String phone, String wilaya, Long priceLevelId,
			BigDecimal creditLimit, boolean active) {
	}

	public record CustomerDetail(long id, String code, String name, String contactName, String address,
			String wilaya, String commune, String phone, String phone2, String email, String rc, String nif,
			String nis, String ai, String taxRegime, boolean tvaExempt, long priceLevelId, BigDecimal creditLimit,
			int paymentTermsDays, String notes, boolean active, boolean counterCustomer, Instant createdAt,
			Instant updatedAt, long version) {

		static CustomerDetail of(Customer c) {
			PartnerFields f = c.fields();
			CustomerTerms t = c.terms();
			return new CustomerDetail(c.getId(), f.code(), f.name(), f.contactName(), f.address(), f.wilaya(),
					f.commune(), f.phone(), f.phone2(), f.email(), f.rc(), f.nif(), f.nis(), f.ai(), t.taxRegime(),
					t.tvaExempt(), t.priceLevelId(), t.creditLimit(), f.paymentTermsDays(), f.notes(), c.isActive(),
					c.isCounterCustomer(), c.getCreatedAt(), c.getUpdatedAt(), c.getVersion());
		}

	}

	public record SupplierDetail(long id, String code, String name, String contactName, String address,
			String wilaya, String commune, String phone, String phone2, String email, String rc, String nif,
			String nis, String ai, int paymentTermsDays, String notes, boolean active, Instant createdAt,
			Instant updatedAt, long version) {

		static SupplierDetail of(Supplier s) {
			PartnerFields f = s.fields();
			return new SupplierDetail(s.getId(), f.code(), f.name(), f.contactName(), f.address(), f.wilaya(),
					f.commune(), f.phone(), f.phone2(), f.email(), f.rc(), f.nif(), f.nis(), f.ai(),
					f.paymentTermsDays(), f.notes(), s.isActive(), s.getCreatedAt(), s.getUpdatedAt(), s.getVersion());
		}

	}

}
