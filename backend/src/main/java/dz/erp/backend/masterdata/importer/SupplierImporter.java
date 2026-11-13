package dz.erp.backend.masterdata.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.masterdata.partner.Supplier;
import dz.erp.backend.masterdata.partner.SupplierRepository;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplier import. Columns: Code*, Nom*, Contact, Adresse, Wilaya, Commune, Téléphone, Téléphone 2, Email, RC,
 * NIF, NIS, AI, Délai de paiement (jours), Notes. On update, empty cells keep the current values.
 */
@Component
class SupplierImporter {

	static final List<Columns.Spec> COLUMNS = PartnerColumns.with(List.of());

	private static final int BATCH = 200;

	private final SupplierRepository suppliers;

	private final EntityManager entityManager;

	SupplierImporter(SupplierRepository suppliers, EntityManager entityManager) {
		this.suppliers = suppliers;
		this.entityManager = entityManager;
	}

	private record Plan(Long existingId, PartnerFields fields) {
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ImportOutcome run(ImportTable table, boolean updateExisting, boolean commit) {
		CompanyScope scope = CompanyScope.current();
		Columns columns = Columns.resolve(table.headers(), COLUMNS);
		Map<String, Long> idByCode = new HashMap<>();
		suppliers.findKeysByCompanyId(scope.companyId()).forEach(k -> idByCode.put(k.code(), k.id()));

		RowChecker check = new RowChecker(columns);
		Map<String, Integer> firstRowOfCode = new HashMap<>();
		List<Plan> plans = new ArrayList<>();
		int toCreate = 0;
		int toUpdate = 0;
		for (ImportTable.Row row : table.rows()) {
			check.at(row);
			String code = check.requiredText("code", FieldLimits.CODE);
			Long existingId = code == null ? null : idByCode.get(code);
			if (code != null) {
				Integer first = firstRowOfCode.putIfAbsent(code, row.number());
				if (first != null) {
					check.error("code", "DUPLICATE_IN_FILE", RowChecker.params("value", code, "firstRow", first));
				}
				if (existingId != null && !updateExisting) {
					check.error("code", "DUPLICATE_CODE", RowChecker.params("value", code));
				}
			}
			Supplier existing = existingId == null || !updateExisting ? null
					: suppliers.findByIdAndCompanyId(existingId, scope.companyId()).orElseThrow();
			PartnerFields fields = PartnerColumns.read(check, code, existing == null,
					existing == null ? null : existing.fields());
			if (!check.rowHasErrors()) {
				plans.add(new Plan(existing == null ? null : existing.getId(), fields));
				if (existing == null) {
					toCreate++;
				}
				else {
					toUpdate++;
				}
			}
		}

		if (commit && !check.hasErrors()) {
			int done = 0;
			for (Plan plan : plans) {
				if (plan.existingId() == null) {
					suppliers.save(new Supplier(scope, plan.fields()));
				}
				else {
					suppliers.findByIdAndCompanyId(plan.existingId(), scope.companyId()).orElseThrow()
						.apply(plan.fields());
				}
				if (++done % BATCH == 0) {
					entityManager.flush();
					entityManager.clear();
				}
			}
			entityManager.flush();
		}
		return new ImportOutcome(table.rows().size(), toCreate, toUpdate, check, List.of());
	}

}
