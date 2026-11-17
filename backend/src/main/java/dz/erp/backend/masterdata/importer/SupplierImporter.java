package dz.erp.backend.masterdata.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.PartnerOpeningBalances;
import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.masterdata.partner.SupplierRepository;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplier import. Columns: Code*, Nom*, Contact, Adresse, Wilaya, Commune, Téléphone, Téléphone 2, Email, RC,
 * NIF, NIS, AI, Délai de paiement (jours), Notes, Solde initial, Date solde initial (report 20: the opening balance,
 * written by the payments module in the SAME transaction). On update, empty cells keep the current values.
 * <p>
 * Prompt 25 (item 0c): read once, written in batches like the customers ({@link CustomerImporter},
 * {@link PartnerWrites}).
 */
@Component
class SupplierImporter {

	static final List<Columns.Spec> COLUMNS = PartnerColumns.with(List.of());

	private static final String TABLE = "supplier";

	private final SupplierRepository suppliers;

	private final EntityManager entityManager;

	private final PartnerOpeningBalances openingBalances;

	private final JdbcClient jdbc;

	SupplierImporter(SupplierRepository suppliers, EntityManager entityManager,
			PartnerOpeningBalances openingBalances, JdbcClient jdbc) {
		this.openingBalances = openingBalances;
		this.suppliers = suppliers;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
	}

	private record Plan(Long existingId, PartnerFields fields, PartnerColumns.Opening opening) {
	}

	/** A supplier of the company as it is now (update: empty cells keep these values). */
	private record Existing(long id, PartnerFields fields) {
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ImportOutcome run(ImportTable table, boolean updateExisting, boolean commit) {
		CompanyScope scope = CompanyScope.current();
		Columns columns = Columns.resolve(table.headers(), COLUMNS);
		Map<String, Long> idByCode = new HashMap<>();
		suppliers.findKeysByCompanyId(scope.companyId()).forEach(k -> idByCode.put(k.code(), k.id()));
		Map<Long, Existing> existingById = updateExisting ? existing(scope) : Map.of();
		Map<Long, PartnerOpeningBalances.Current> openingBySupplier = updateExisting
				? openingBalances.current(PartnerOpeningBalances.Partner.SUPPLIER, idByCode.values()) : Map.of();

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
			Existing existing = existingId == null || !updateExisting ? null : existingById.get(existingId);
			PartnerFields fields = PartnerColumns.read(check, code, existing == null,
					existing == null ? null : existing.fields());
			PartnerColumns.Opening opening = PartnerColumns.readOpening(check,
					existing == null ? null : openingBySupplier.get(existing.id()));
			if (!check.rowHasErrors()) {
				plans.add(new Plan(existing == null ? null : existing.id(), fields, opening));
				if (existing == null) {
					toCreate++;
				}
				else {
					toUpdate++;
				}
			}
		}

		if (commit && !check.hasErrors()) {
			write(scope, plans);
		}
		return new ImportOutcome(table.rows().size(), toCreate, toUpdate, check, List.of());
	}

	/** Every supplier of the company, read once (instead of one SELECT per row of the file). */
	private Map<Long, Existing> existing(CompanyScope scope) {
		Map<Long, Existing> byId = new HashMap<>();
		jdbc.sql("SELECT id, " + PartnerWrites.commonColumns() + " FROM supplier WHERE company_id = ?")
			.param(scope.companyId())
			.query((rs, i) -> byId.put(rs.getLong("id"), new Existing(rs.getLong("id"), PartnerWrites.fields(rs))))
			.list();
		return byId;
	}

	/** The writes of a valid file, in batches, then the opening balances (payments module, same transaction). */
	private void write(CompanyScope scope, List<Plan> plans) {
		entityManager.flush();
		PartnerWrites.useCustomPlans(jdbc);
		Long user = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		List<PartnerOpeningBalances.Change> openings = new ArrayList<>();
		for (int from = 0; from < plans.size(); from += PartnerWrites.CHUNK) {
			List<Plan> chunk = plans.subList(from, Math.min(plans.size(), from + PartnerWrites.CHUNK));
			List<Plan> created = chunk.stream().filter(p -> p.existingId() == null).toList();
			List<Plan> updated = chunk.stream().filter(p -> p.existingId() != null).toList();
			Map<String, Long> newIds = PartnerWrites.insert(jdbc, TABLE, scope, user,
					created.stream().map(Plan::fields).toList(), List.of());
			PartnerWrites.update(jdbc, TABLE, scope, user, updated.stream().map(Plan::existingId).toList(),
					updated.stream().map(Plan::fields).toList(), List.of());
			for (Plan plan : chunk) {
				if (plan.opening() != null && (plan.existingId() != null || plan.opening().amount().signum() != 0)) {
					long id = plan.existingId() != null ? plan.existingId() : newIds.get(plan.fields().code());
					openings.add(new PartnerOpeningBalances.Change(id, plan.opening().amount(), plan.opening().date()));
				}
			}
		}
		openingBalances.setAll(PartnerOpeningBalances.Partner.SUPPLIER, openings);
	}

}
