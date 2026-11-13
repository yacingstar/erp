package dz.erp.backend.masterdata.partner;

import java.util.Map;

import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;

import org.springframework.data.jpa.domain.Specification;

/** List filters shared by customers and suppliers. */
final class PartnerSearch {

	/** Sortable list columns: API name → entity property. */
	static final Map<String, String> SORTABLE = Map.of("code", "code", "name", "name", "wilaya", "wilaya",
			"createdAt", "createdAt", "updatedAt", "updatedAt");

	private PartnerSearch() {
	}

	/** Company + status + (q in code, name, phone or phone 2) + wilaya. */
	static <T extends Partner> Specification<T> spec(long companyId, String q, ArchiveFilter status, String wilaya) {
		Specification<T> spec = Specs.<T>inCompany(companyId).and(Specs.archive(status));
		if (q != null) {
			spec = spec.and((root, query, cb) -> cb.or(Specs.containsIgnoreCase(cb, root.get("code"), q),
					Specs.containsIgnoreCase(cb, root.get("name"), q),
					Specs.containsIgnoreCase(cb, root.get("phone"), q),
					Specs.containsIgnoreCase(cb, root.get("phone2"), q)));
		}
		if (wilaya != null) {
			spec = spec.and((root, query, cb) -> cb.equal(cb.lower(root.get("wilaya")), wilaya.toLowerCase()));
		}
		return spec;
	}

}
