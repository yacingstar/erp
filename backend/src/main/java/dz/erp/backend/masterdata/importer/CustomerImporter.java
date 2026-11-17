package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.PartnerOpeningBalances;
import dz.erp.backend.masterdata.partner.CustomerRepository;
import dz.erp.backend.masterdata.partner.CustomerTerms;
import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelRepository;
import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.jdbc.core.simple.JdbcClient;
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
 * <p>
 * Prompt 25 (item 0c): the existing customers and their opening balances are read ONCE for the whole file, and the
 * rows are written in batches ({@link PartnerWrites}, {@link PartnerOpeningBalances#setAll}); same checks, same
 * result as the former row-by-row JPA path.
 */
@Component
class CustomerImporter {

	static final List<Columns.Spec> COLUMNS = PartnerColumns.with(List.of(
			Columns.Spec.optional("taxRegime", "Régime fiscal"),
			Columns.Spec.optional("tvaExempt", "Exonéré TVA"),
			Columns.Spec.optional("priceLevel", "Niveau de prix"),
			Columns.Spec.optional("creditLimit", "Plafond de crédit")));

	private static final String TABLE = "customer";

	private final CustomerRepository customers;

	private final PriceLevelRepository priceLevelRepository;

	private final PriceLevelService priceLevels;

	private final EntityManager entityManager;

	private final PartnerOpeningBalances openingBalances;

	private final JdbcClient jdbc;

	CustomerImporter(CustomerRepository customers, PriceLevelRepository priceLevelRepository,
			PriceLevelService priceLevels, EntityManager entityManager, PartnerOpeningBalances openingBalances,
			JdbcClient jdbc) {
		this.openingBalances = openingBalances;
		this.customers = customers;
		this.priceLevelRepository = priceLevelRepository;
		this.priceLevels = priceLevels;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
	}

	private record Plan(Long existingId, PartnerFields fields, CustomerTerms terms, PartnerColumns.Opening opening) {
	}

	/** A customer of the company as it is now (update: empty cells keep these values). */
	private record Existing(long id, PartnerFields fields, CustomerTerms terms) {
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ImportOutcome run(ImportTable table, boolean updateExisting, boolean commit) {
		CompanyScope scope = CompanyScope.current();
		Columns columns = Columns.resolve(table.headers(), COLUMNS);
		Map<String, Long> idByCode = new HashMap<>();
		customers.findKeysByCompanyId(scope.companyId()).forEach(k -> idByCode.put(k.code(), k.id()));
		Map<Long, Existing> existingById = updateExisting ? existing(scope) : Map.of();
		Map<Long, PartnerOpeningBalances.Current> openingByCustomer = updateExisting
				? openingBalances.current(PartnerOpeningBalances.Partner.CUSTOMER, idByCode.values()) : Map.of();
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
			Existing existing = existingId == null || !updateExisting ? null : existingById.get(existingId);
			PartnerFields fields = PartnerColumns.read(check, code, existing == null,
					existing == null ? null : existing.fields());
			PartnerColumns.Opening opening = PartnerColumns.readOpening(check,
					existing == null ? null : openingByCustomer.get(existing.id()));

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
				plans.add(new Plan(existing == null ? null : existing.id(), fields, terms, opening));
			}
		}

		if (commit && !check.hasErrors()) {
			write(scope, plans);
		}
		return new ImportOutcome(table.rows().size(), toCreate, toUpdate, check, List.of());
	}

	/** Every customer of the company, read once (instead of one SELECT per row of the file). */
	private Map<Long, Existing> existing(CompanyScope scope) {
		Map<Long, Existing> byId = new HashMap<>();
		jdbc.sql("SELECT id, " + PartnerWrites.commonColumns() + ", tax_regime, tva_exempt, price_level_id, credit_limit"
				+ " FROM customer WHERE company_id = ?")
			.param(scope.companyId())
			.query((rs, i) -> byId.put(rs.getLong("id"), new Existing(rs.getLong("id"), PartnerWrites.fields(rs),
					new CustomerTerms(rs.getString("tax_regime"), rs.getBoolean("tva_exempt"),
							rs.getLong("price_level_id"), rs.getBigDecimal("credit_limit")))))
			.list();
		return byId;
	}

	/** The writes of a valid file, in batches, then the opening balances (payments module, same transaction). */
	private void write(CompanyScope scope, List<Plan> plans) {
		entityManager.flush();                     // anything JPA created while checking exists before the batch writes
		PartnerWrites.useCustomPlans(jdbc);
		Long user = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		List<PartnerOpeningBalances.Change> openings = new ArrayList<>();
		for (int from = 0; from < plans.size(); from += PartnerWrites.CHUNK) {
			List<Plan> chunk = plans.subList(from, Math.min(plans.size(), from + PartnerWrites.CHUNK));
			List<Plan> created = chunk.stream().filter(p -> p.existingId() == null).toList();
			List<Plan> updated = chunk.stream().filter(p -> p.existingId() != null).toList();
			Map<String, Long> newIds = PartnerWrites.insert(jdbc, TABLE, scope, user,
					created.stream().map(Plan::fields).toList(), extras(created));
			PartnerWrites.update(jdbc, TABLE, scope, user, updated.stream().map(Plan::existingId).toList(),
					updated.stream().map(Plan::fields).toList(), extras(updated));
			for (Plan plan : chunk) {
				if (plan.opening() != null && (plan.existingId() != null || plan.opening().amount().signum() != 0)) {
					long id = plan.existingId() != null ? plan.existingId() : newIds.get(plan.fields().code());
					openings.add(new PartnerOpeningBalances.Change(id, plan.opening().amount(), plan.opening().date()));
				}
			}
		}
		openingBalances.setAll(PartnerOpeningBalances.Partner.CUSTOMER, openings);
	}

	private static List<PartnerWrites.Extra> extras(List<Plan> plans) {
		return List.of(
				PartnerWrites.Extra.text("tax_regime", plans.stream().map(p -> p.terms().taxRegime()).toList()),
				PartnerWrites.Extra.bool("tva_exempt", plans.stream().map(p -> p.terms().tvaExempt()).toList()),
				PartnerWrites.Extra.bigint("price_level_id", plans.stream().map(p -> p.terms().priceLevelId()).toList()),
				PartnerWrites.Extra.numeric("credit_limit", plans.stream().map(p -> p.terms().creditLimit()).toList()));
	}

}
