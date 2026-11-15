package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.PartnerOpeningBalances;
import dz.erp.backend.masterdata.partner.Customer;
import dz.erp.backend.masterdata.partner.CustomerRepository;
import dz.erp.backend.masterdata.partner.CustomerTerms;
import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelRepository;
import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer import. Columns: Code*, Nom*, Contact, Adresse, Wilaya, Commune, Téléphone, Téléphone 2, Email, RC,
 * NIF, NIS, AI, Régime fiscal (NORMAL / IFU), Exonéré TVA (oui / non), Niveau de prix (by name; empty = default
 * level), Plafond de crédit (empty = no limit), Délai de paiement (jours), Notes, Solde initial, Date solde initial
 * (report 20: the opening balance, written by the payments module in the SAME transaction, see
 * {@link PartnerColumns#readOpening}).
 * On update, empty cells keep the current values (so a credit limit can't be REMOVED by import).
 */
@Component
class CustomerImporter {

	static final List<Columns.Spec> COLUMNS = PartnerColumns.with(List.of(
			Columns.Spec.optional("taxRegime", "Régime fiscal"),
			Columns.Spec.optional("tvaExempt", "Exonéré TVA"),
			Columns.Spec.optional("priceLevel", "Niveau de prix"),
			Columns.Spec.optional("creditLimit", "Plafond de crédit")));

	private static final int BATCH = 200;

	private final CustomerRepository customers;

	private final PriceLevelRepository priceLevelRepository;

	private final PriceLevelService priceLevels;

	private final EntityManager entityManager;

	private final PartnerOpeningBalances openingBalances;

	CustomerImporter(CustomerRepository customers, PriceLevelRepository priceLevelRepository,
			PriceLevelService priceLevels, EntityManager entityManager, PartnerOpeningBalances openingBalances) {
		this.openingBalances = openingBalances;
		this.customers = customers;
		this.priceLevelRepository = priceLevelRepository;
		this.priceLevels = priceLevels;
		this.entityManager = entityManager;
	}

	private record Plan(Long existingId, PartnerFields fields, CustomerTerms terms, PartnerColumns.Opening opening) {
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ImportOutcome run(ImportTable table, boolean updateExisting, boolean commit) {
		CompanyScope scope = CompanyScope.current();
		Columns columns = Columns.resolve(table.headers(), COLUMNS);
		Map<String, Long> idByCode = new HashMap<>();
		customers.findKeysByCompanyId(scope.companyId()).forEach(k -> idByCode.put(k.code(), k.id()));
		Map<String, PriceLevel> levelByName = new HashMap<>();
		priceLevelRepository.findByCompanyIdOrderBySortOrderAscNameAsc(scope.companyId())
			.forEach(l -> levelByName.put(l.getName().toLowerCase(Locale.ROOT), l));
		long defaultLevelId = priceLevels.defaultLevel().getId();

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
			Customer existing = existingId == null || !updateExisting ? null
					: customers.findByIdAndCompanyId(existingId, scope.companyId()).orElseThrow();
			PartnerFields fields = PartnerColumns.read(check, code, existing == null,
					existing == null ? null : existing.fields());
			PartnerColumns.Opening opening = PartnerColumns.readOpening(check, openingBalances,
					PartnerOpeningBalances.Partner.CUSTOMER, existing == null ? null : existing.getId());

			String taxRegime = check.oneOf("taxRegime", List.of("NORMAL", "IFU"));
			Boolean tvaExempt = check.yesNo("tvaExempt");
			BigDecimal creditLimit = check.decimal("creditLimit", BigDecimal.ZERO, false, 2, 16);
			Long levelId = null;
			String levelName = check.text("priceLevel", FieldLimits.NAME);
			if (levelName != null) {
				PriceLevel level = levelByName.get(levelName.toLowerCase(Locale.ROOT));
				if (level == null) {
					check.error("priceLevel", "UNKNOWN_REFERENCE", RowChecker.params("value", levelName));
				}
				else if (!level.isActive()) {
					check.error("priceLevel", "ARCHIVED_REFERENCE", RowChecker.params("value", levelName));
				}
				else {
					levelId = level.getId();
				}
			}

			if (!check.rowHasErrors()) {
				CustomerTerms terms;
				if (existing == null) {
					terms = new CustomerTerms(taxRegime == null ? "NORMAL" : taxRegime, Boolean.TRUE.equals(tvaExempt),
							levelId == null ? defaultLevelId : levelId, creditLimit);
					toCreate++;
				}
				else {
					CustomerTerms now = existing.terms();
					terms = new CustomerTerms(PartnerColumns.pick(taxRegime, now.taxRegime()),
							tvaExempt == null ? now.tvaExempt() : tvaExempt,
							PartnerColumns.pick(levelId, now.priceLevelId()),
							PartnerColumns.pick(creditLimit, now.creditLimit()));
					toUpdate++;
				}
				plans.add(new Plan(existing == null ? null : existing.getId(), fields, terms, opening));
			}
		}

		if (commit && !check.hasErrors()) {
			int done = 0;
			for (Plan plan : plans) {
				long id;
				if (plan.existingId() == null) {
					id = customers.save(new Customer(scope, plan.fields(), plan.terms())).getId();
				}
				else {
					customers.findByIdAndCompanyId(plan.existingId(), scope.companyId()).orElseThrow()
						.apply(plan.fields(), plan.terms());
					id = plan.existingId();
				}
				if (plan.opening() != null && (plan.existingId() != null || plan.opening().amount().signum() != 0)) {
					entityManager.flush();                          // the customer row exists before its opening balance
					openingBalances.set(PartnerOpeningBalances.Partner.CUSTOMER, id, plan.opening().amount(),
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
