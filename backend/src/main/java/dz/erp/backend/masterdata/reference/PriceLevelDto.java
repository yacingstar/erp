package dz.erp.backend.masterdata.reference;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/masterdata/price-levels. */
public final class PriceLevelDto {

	private PriceLevelDto() {
	}

	/**
	 * @param sortOrder display order (null = 0)
	 * @param isDefault true = this level becomes THE default (the previous default stops being it). false on the
	 *                  current default is refused: choose another default instead.
	 */
	public record Request(@NotBlank @Size(max = FieldLimits.NAME) String name, @Min(0) @Max(9999) Integer sortOrder,
			Boolean isDefault) {

		public Request {
			name = Inputs.clean(name);
		}

		int sortOrderOrZero() {
			return sortOrder == null ? 0 : sortOrder;
		}

		boolean wantsDefault() {
			return Boolean.TRUE.equals(isDefault);
		}

	}

	public record Response(long id, String name, int sortOrder, boolean isDefault, boolean active) {

		static Response of(PriceLevel l) {
			return new Response(l.getId(), l.getName(), l.getSortOrder(), l.isDefault(), l.isActive());
		}

	}

}
