package dz.erp.backend.masterdata.reference;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/masterdata/units. */
public final class UnitDto {

	private UnitDto() {
	}

	public record Request(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String nameFr, @Size(max = FieldLimits.NAME) String nameAr) {

		public Request {
			code = Inputs.clean(code);
			nameFr = Inputs.clean(nameFr);
			nameAr = Inputs.clean(nameAr);
		}

	}

	public record Response(long id, String code, String nameFr, String nameAr, boolean active) {

		static Response of(Unit u) {
			return new Response(u.getId(), u.getCode(), u.getNameFr(), u.getNameAr(), u.isActive());
		}

	}

}
