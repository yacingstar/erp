package dz.erp.backend.platform.settings;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/**
 * JSON shapes of /api/settings/company. PUT = the whole object: {@code allowNegativeStock} left out (or null) means
 * false, {@code maxDiscountPct} left out means 0 and {@code documentLanguage} left out means FR, like every other
 * field left out ({@code capitalSocial} left out = none, not printed). The logo has its own endpoints (/api/settings/company/logo); the answer only says {@code hasLogo}.
 */
public final class CompanySettingsDto {

	private CompanySettingsDto() {
	}

	public record Request(@NotBlank @Size(max = FieldLimits.NAME) String legalName,
			@Size(max = FieldLimits.NAME) String tradeName, @Size(max = FieldLimits.CODE) String legalForm,
			@Size(max = FieldLimits.TEXT) String address, @Size(max = FieldLimits.NAME) String wilaya,
			@Size(max = FieldLimits.NAME) String commune, @Size(max = FieldLimits.CODE) String phone,
			@Email @Size(max = FieldLimits.TEXT) String email, @Size(max = FieldLimits.CODE) String rc,
			@Size(max = FieldLimits.CODE) String nif, @Size(max = FieldLimits.CODE) String nis,
			@Size(max = FieldLimits.CODE) String ai, @Size(max = FieldLimits.CODE) String rib,
			@Size(max = FieldLimits.NAME) String bankName, @NotNull @Pattern(regexp = "NORMAL|IFU") String taxRegime,
			Boolean allowNegativeStock,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal maxDiscountPct,
			@Pattern(regexp = "FR|AR|BILINGUAL") String documentLanguage,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal capitalSocial, Long version) {

		public Request {
			legalName = Inputs.clean(legalName);
			tradeName = Inputs.clean(tradeName);
			legalForm = Inputs.clean(legalForm);
			address = Inputs.clean(address);
			wilaya = Inputs.clean(wilaya);
			commune = Inputs.clean(commune);
			phone = Inputs.clean(phone);
			email = Inputs.clean(email);
			rc = Inputs.clean(rc);
			nif = Inputs.clean(nif);
			nis = Inputs.clean(nis);
			ai = Inputs.clean(ai);
			rib = Inputs.clean(rib);
			bankName = Inputs.clean(bankName);
		}

	}

	/**
	 * @param allowNegativeStock false (default) = a stock move that would leave a level below 0 is refused
	 * @param maxDiscountPct     highest line / global discount % without sales.price_override (0 = none)
	 * @param documentLanguage   default language of the printed documents: FR, AR, BILINGUAL
	 * @param capitalSocial      share capital printed on the documents ("Capital social : ... DA"); null = not printed
	 * @param hasLogo            read-only: a logo was uploaded (POST /api/settings/company/logo)
	 * @param currency           read-only (DZD in v1)
	 */
	public record Response(long id, String legalName, String tradeName, String legalForm, String address,
			String wilaya, String commune, String phone, String email, String rc, String nif, String nis, String ai,
			String rib, String bankName, String taxRegime, boolean allowNegativeStock, BigDecimal maxDiscountPct,
			String documentLanguage, BigDecimal capitalSocial, boolean hasLogo, String currency, Instant updatedAt,
			long version) {
	}

}
