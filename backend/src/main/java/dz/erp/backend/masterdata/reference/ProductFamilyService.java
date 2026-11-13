package dz.erp.backend.masterdata.reference;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import dz.erp.backend.masterdata.product.ProductRepository;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Product families (a tree by parent_id). On top of the {@link TaxRateService} pattern:
 * <ul>
 *   <li>names are unique per company, ignoring case ("Boissons" = "boissons");</li>
 *   <li>a family can't become its own ancestor (FAMILY_CYCLE);</li>
 *   <li>archive: IN_USE while active products or active sub-families use it; unarchive: refused while the parent
 *       is archived (PARENT_ARCHIVED).</li>
 * </ul>
 */
@Service
@Transactional
public class ProductFamilyService {

	private final ProductFamilyRepository families;

	private final ProductRepository products;

	ProductFamilyService(ProductFamilyRepository families, ProductRepository products) {
		this.families = families;
		this.products = products;
	}

	@Transactional(readOnly = true)
	public List<ProductFamily> list(ArchiveFilter status, String q) {
		return all().stream()
			.filter(f -> status.accepts(f.isActive()))
			.filter(f -> Specs.matches(q, f.getName()))
			.toList();
	}

	/** The families as a tree, sorted by name. A family whose parent is filtered out is shown at the top level. */
	@Transactional(readOnly = true)
	public List<ProductFamilyDto.Node> tree(ArchiveFilter status) {
		List<ProductFamily> shown = list(status, null);
		Set<Long> shownIds = new HashSet<>();
		shown.forEach(f -> shownIds.add(f.getId()));
		Map<Long, List<ProductFamily>> children = new HashMap<>();
		List<ProductFamily> roots = new ArrayList<>();
		for (ProductFamily f : shown) {
			if (f.getParentId() == null || !shownIds.contains(f.getParentId())) {
				roots.add(f);
			}
			else {
				children.computeIfAbsent(f.getParentId(), k -> new ArrayList<>()).add(f);
			}
		}
		return roots.stream().map(f -> node(f, children)).toList();
	}

	private static ProductFamilyDto.Node node(ProductFamily f, Map<Long, List<ProductFamily>> children) {
		List<ProductFamilyDto.Node> kids = children.getOrDefault(f.getId(), List.of()).stream()
			.map(child -> node(child, children))
			.toList();
		return new ProductFamilyDto.Node(f.getId(), f.getName(), f.getParentId(), f.isActive(), kids);
	}

	@Transactional(readOnly = true)
	public ProductFamily get(long id) {
		return find(id);
	}

	public ProductFamily create(ProductFamilyDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		if (families.existsByCompanyIdAndNameIgnoreCase(scope.companyId(), request.name())) {
			throw Errors.duplicateName(request.name());
		}
		if (request.parentId() != null) {
			requireUsable(request.parentId(), null, "parentId");
		}
		return families.save(new ProductFamily(scope, request.name(), request.parentId()));
	}

	public ProductFamily update(long id, ProductFamilyDto.Request request) {
		ProductFamily family = find(id);
		if (families.existsByCompanyIdAndNameIgnoreCaseAndIdNot(family.getCompanyId(), request.name(), id)) {
			throw Errors.duplicateName(request.name());
		}
		if (request.parentId() != null) {
			requireUsable(request.parentId(), family.getParentId(), "parentId");
			if (isSelfOrDescendant(request.parentId(), id)) {
				throw Errors.badRequest("FAMILY_CYCLE", "Une famille ne peut pas être placée sous elle-même.",
						Map.of("parentId", request.parentId()));
			}
		}
		family.change(request.name(), request.parentId());
		return family;
	}

	public ProductFamily archive(long id) {
		ProductFamily family = find(id);
		long usedByProducts = products.countByCompanyIdAndFamilyIdAndActiveTrue(family.getCompanyId(), id);
		long activeChildren = families.countByCompanyIdAndParentIdAndActiveTrue(family.getCompanyId(), id);
		if (usedByProducts > 0 || activeChildren > 0) {
			Map<String, Long> counts = new LinkedHashMap<>();
			if (usedByProducts > 0) {
				counts.put("products", usedByProducts);
			}
			if (activeChildren > 0) {
				counts.put("families", activeChildren);
			}
			throw Errors.inUse(counts);
		}
		family.archive();
		return family;
	}

	public ProductFamily unarchive(long id) {
		ProductFamily family = find(id);
		if (family.getParentId() != null && !find(family.getParentId()).isActive()) {
			throw Errors.conflict("PARENT_ARCHIVED", "La famille parente est archivée : désarchivez-la d'abord.",
					Map.of("parentId", family.getParentId()));
		}
		family.unarchive();
		return family;
	}

	/** Same rule as {@link TaxRateService#requireUsable}. */
	@Transactional(readOnly = true)
	public ProductFamily requireUsable(Long id, Long currentId, String field) {
		ProductFamily family = families.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!family.isActive() && !Objects.equals(id, currentId)) {
			throw Errors.invalidReference(field, id);
		}
		return family;
	}

	/** The id of {@code familyId} and of all its sub-families (any depth), for the product list filter. */
	@Transactional(readOnly = true)
	public Set<Long> withDescendants(long familyId) {
		Map<Long, List<Long>> childrenOf = new HashMap<>();
		for (ProductFamily f : all()) {
			if (f.getParentId() != null) {
				childrenOf.computeIfAbsent(f.getParentId(), k -> new ArrayList<>()).add(f.getId());
			}
		}
		Set<Long> result = new HashSet<>();
		List<Long> toVisit = new ArrayList<>(List.of(familyId));
		while (!toVisit.isEmpty()) {
			Long current = toVisit.removeLast();
			if (result.add(current)) {
				toVisit.addAll(childrenOf.getOrDefault(current, List.of()));
			}
		}
		return result;
	}

	/** True if {@code candidateParent} is {@code id} itself or one of its descendants (walks up the parents). */
	private boolean isSelfOrDescendant(long candidateParent, long id) {
		Map<Long, Long> parentOf = new HashMap<>();
		all().forEach(f -> parentOf.put(f.getId(), f.getParentId()));
		Set<Long> seen = new HashSet<>();
		Long current = candidateParent;
		while (current != null && seen.add(current)) {
			if (current == id) {
				return true;
			}
			current = parentOf.get(current);
		}
		return false;
	}

	private List<ProductFamily> all() {
		return families.findByCompanyIdOrderByNameAsc(CompanyScope.current().companyId());
	}

	private ProductFamily find(long id) {
		return families.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
