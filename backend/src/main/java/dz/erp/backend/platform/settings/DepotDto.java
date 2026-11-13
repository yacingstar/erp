package dz.erp.backend.platform.settings;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/settings/depots. */
public final class DepotDto {

	private DepotDto() {
	}

	public record Request(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@NotBlank @Size(max = FieldLimits.NAME) String name, @Size(max = FieldLimits.TEXT) String address,
			@Size(max = FieldLimits.NAME) String wilaya, @Size(max = FieldLimits.CODE) String phone) {

		public Request {
			code = Inputs.clean(code);
			name = Inputs.clean(name);
			address = Inputs.clean(address);
			wilaya = Inputs.clean(wilaya);
			phone = Inputs.clean(phone);
		}

	}

	public record Response(long id, String code, String name, String address, String wilaya, String phone,
			boolean active) {
	}

}
