package dz.erp.backend.masterdata.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.PartnerOpeningBalances;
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
 * NIF, NIS, AI, Délai de paiement (jours), Notes, Solde initial, Date solde initial (report 20: the opening balance,
 * written by the payments module in the SAME transaction). On update, empty cells keep the current values.
 */
@Component
class SupplierImporter {

	static final List<Columns.Spec> COLUMNS = PartnerColumns.with(List.of());

	private static final int BATCH = 200;

	private final SupplierRepository suppliers;

	private final EntityManager entityManager;

	private final PartnerOpeningBalances openingBalances;

	SupplierImporter(SupplierRepository suppliers, EntityManager entityManager,
			PartnerOpeningBalances openingBalances) {
		this.openingBalances = openingBalances;
		this.suppliers = suppliers;
		this.entityManager = entityManager;
	}

	private record Plan(Long existingId, PartnerFields fields, PartnerColumns.Opening opening) {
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
			PartnerColumns.Opening opening = PartnerColumns.readOpening(check, openingBalances,
					PartnerOpeningBalances.Partner.SUPPLIER, existing == null ? null : existing.getId());
			if (!check.rowHasErrors()) {
				plans.add(new Plan(existing == null ? null : existing.getId(), fields, opening));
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
				long id;
				if (plan.existingId() == null) {
					id = suppliers.save(new Supplier(scope, plan.fields())).getId();
				}
				else {
					suppliers.findByIdAndCompanyId(plan.existingId(), scope.companyId()).orElseThrow()
						.apply(plan.fields());
					id = plan.existingId();
				}
				if (plan.opening() != null && (plan.existingId() != null || plan.opening().amount().signum() != 0)) {
					entityManager.flush();                          // the supplier row exists before its opening balance
					openingBalances.set(PartnerOpeningBalances.Partner.SUPPLIER, id, plan.opening().amount(),
							plan.opening().date());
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
