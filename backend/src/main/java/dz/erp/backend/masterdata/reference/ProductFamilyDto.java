package dz.erp.backend.masterdata.reference;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/masterdata/families. */
public final class ProductFamilyDto {

	private ProductFamilyDto() {
	}

	/** @param parentId null = top-level family */
	public record Request(@NotBlank @Size(max = FieldLimits.NAME) String name, @Positive Long parentId) {

		public Request {
			name = Inputs.clean(name);
		}

	}

	public record Response(long id, String name, Long parentId, boolean active) {

		static Response of(ProductFamily f) {
			return new Response(f.getId(), f.getName(), f.getParentId(), f.isActive());
		}

	}

	/** One node of GET /families/tree. */
	public record Node(long id, String name, Long parentId, boolean active, List<Node> children) {
	}

}
