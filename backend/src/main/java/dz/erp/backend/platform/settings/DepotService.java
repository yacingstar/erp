package dz.erp.backend.platform.settings;

import java.util.List;

import dz.erp.backend.platform.plan.PlanLimits;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.CompanyLocks;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Depots of the current company. Archive instead of delete; the LAST active depot can't be archived
 * (LAST_ACTIVE_DEPOT): a company always needs somewhere to keep its stock. A per-company lock makes two
 * simultaneous archives of the last two depots run one after the other, so the second one sees the first.
 * <p>
 * Plan limit: creating or unarchiving a depot when the tenant's active depots (all companies) already reach
 * tenant.max_depots → 409 PLAN_LIMIT_REACHED ({@link PlanLimits}).
 * <p>
 * Note: a user's depots are computed at login / company switch; a newly archived depot leaves their list at the
 * next login (same as other permission changes, see BLUEPRINT pending items).
 */
@Service
@Transactional
class DepotService {

	private static final String LOCK = "depot_active";

	private final DepotRepository depots;

	private final CompanyLocks locks;

	private final PlanLimits planLimits;

	DepotService(DepotRepository depots, CompanyLocks locks, PlanLimits planLimits) {
		this.depots = depots;
		this.locks = locks;
		this.planLimits = planLimits;
	}

	@Transactional(readOnly = true)
	List<Depot> list(ArchiveFilter status, String q) {
		return depots.findByCompanyIdOrderByCodeAsc(CompanyScope.current().companyId()).stream()
			.filter(d -> status.accepts(d.isActive()))
			.filter(d -> Specs.matches(q, d.getCode(), d.toResponse().name()))
			.toList();
	}

	@Transactional(readOnly = true)
	Depot get(long id) {
		return find(id);
	}

	Depot create(DepotDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		if (depots.existsByCompanyIdAndCode(scope.companyId(), request.code())) {
			throw Errors.duplicateCode(request.code());
		}
		planLimits.requireDepotSlot();
		return depots.save(new Depot(scope, request));
	}

	Depot update(long id, DepotDto.Request request) {
		Depot depot = find(id);
		if (depots.existsByCompanyIdAndCodeAndIdNot(depot.getCompanyId(), request.code(), id)) {
			throw Errors.duplicateCode(request.code());
		}
		depot.apply(request);
		return depot;
	}

	Depot archive(long id) {
		Depot depot = find(id);
		if (!depot.isActive()) {
			return depot;
		}
		locks.lock(LOCK, depot.getCompanyId());
		if (depots.countByCompanyIdAndActiveTrue(depot.getCompanyId()) <= 1) {
			throw Errors.conflict("LAST_ACTIVE_DEPOT", "Impossible d'archiver le dernier dépôt actif.");
		}
		depot.archive();
		return depot;
	}

	Depot unarchive(long id) {
		Depot depot = find(id);
		if (!depot.isActive()) {
			planLimits.requireDepotSlot();
			depot.unarchive();
		}
		return depot;
	}

	private Depot find(long id) {
		return depots.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
