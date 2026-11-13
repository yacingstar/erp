package dz.erp.backend.masterdata.reference;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/masterdata/tax-rates. */
public final class TaxRateDto {

	private TaxRateDto() {
	}

	/** Create and update (PUT sends the whole row). */
	public record Request(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String name,
			@NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal rate) {

		public Request {
			code = Inputs.clean(code);
			name = Inputs.clean(name);
		}

	}

	public record Response(long id, String code, String name, BigDecimal rate, boolean active) {

		static Response of(TaxRate t) {
			return new Response(t.getId(), t.getCode(), t.getName(), t.getRate(), t.isActive());
		}

	}

}
