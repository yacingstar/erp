package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.CompanyDirectory.DepotInfo;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Treasury accounts (BLUEPRINT Group 6): CRUD + archive, balances, and the lookups the payments use.
 * <ul>
 *   <li>CASH = a cash box: a depot is required (the cash box of that depot); BANK / CCP: optional depot;</li>
 *   <li>the kind never changes; code unique per company (DUPLICATE_CODE);</li>
 *   <li>archive refused while the cash box has an OPEN session (CASH_SESSION_OPEN) or while the balance is not 0
 *       (ACCOUNT_BALANCE_NOT_ZERO: move the money out first);</li>
 *   <li>depot access: a cash box of a depot the user may not use is hidden (lists) / not found (by id) / refused when
 *       used (DEPOT_NOT_ACCESSIBLE); accounts without depot are visible to every user with the permission.</li>
 * </ul>
 */
@Service
@Transactional
public class TreasuryAccounts {

	private final TreasuryAccountRepository accounts;

	private final CashSessionRepository sessions;

	private final CompanyDirectory companies;

	private final TreasuryLedger ledger;

	private final JdbcClient jdbc;

	TreasuryAccounts(TreasuryAccountRepository accounts, CashSessionRepository sessions, CompanyDirectory companies,
			TreasuryLedger ledger, JdbcClient jdbc) {
		this.accounts = accounts;
		this.sessions = sessions;
		this.companies = companies;
		this.ledger = ledger;
		this.jdbc = jdbc;
	}

	// ---------- reads ----------

	@Transactional(readOnly = true)
	public List<TreasuryDto.Account> list(String kind, ArchiveFilter filter) {
		long companyId = CompanyScope.current().companyId();
		List<TreasuryAccount> all = accounts.findAll((root, query, cb) -> cb.equal(root.get("companyId"), companyId))
			.stream()
			.filter(a -> kind == null || kind.equals(a.getKind()))
			.filter(a -> filter.accepts(a.isActive()))
			.filter(TreasuryAccounts::visible)
			.sorted(java.util.Comparator.comparing(TreasuryAccount::getCode))
			.toList();
		return dtos(all);
	}

	@Transactional(readOnly = true)
	public TreasuryDto.Account get(long id) {
		return dtos(List.of(find(id))).getFirst();
	}

	/** The account of the current company, visible to the user; 404 otherwise. */
	@Transactional(readOnly = true)
	public TreasuryAccount find(long id) {
		TreasuryAccount account = accounts.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		if (!visible(account)) {
			throw Errors.notFound();
		}
		return account;
	}

	/**
	 * An account typed in a request ({@code field}): this company's, ACTIVE (else 400 INVALID_REFERENCE) and, for a
	 * cash box, of a depot the user may use (else 403 DEPOT_NOT_ACCESSIBLE).
	 */
	@Transactional(readOnly = true)
	public TreasuryAccount requireUsable(long id, String field) {
		TreasuryAccount account = accounts.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.filter(TreasuryAccount::isActive)
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (account.getDepotId() != null) {
			DepotAccess.requireUsable(account.getDepotId(), field);
		}
		return account;
	}

	/** Any account of the company by id (no access check: for reversals of movements already written). */
	@Transactional(readOnly = true)
	public TreasuryAccount byId(long id) {
		return accounts.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

	@Transactional(readOnly = true)
	public Map<Long, TreasuryAccount> byIds(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return accounts.findByCompanyIdAndIdIn(CompanyScope.current().companyId(), ids).stream()
			.collect(Collectors.toMap(TreasuryAccount::getId, a -> a));
	}

	/** The active cash boxes of a depot, oldest first. */
	@Transactional(readOnly = true)
	public List<TreasuryAccount> depotCashBoxes(long depotId) {
		return accounts.findByCompanyIdAndKindAndDepotIdAndActiveTrueOrderByIdAsc(CompanyScope.current().companyId(),
				TreasuryAccount.CASH, depotId);
	}

	/** The active BANK and CCP accounts. */
	@Transactional(readOnly = true)
	public List<TreasuryAccount> activeBankAccounts() {
		return accounts.findByCompanyIdAndKindInAndActiveTrueOrderByIdAsc(CompanyScope.current().companyId(),
				List.of(TreasuryAccount.BANK, TreasuryAccount.CCP));
	}

	/** A cash box can only be seen by users of its depot (accounts without depot: everybody). */
	static boolean visible(TreasuryAccount account) {
		return account.getDepotId() == null || DepotAccess.canUse(account.getDepotId());
	}

	// ---------- writes ----------

	public TreasuryDto.Account create(TreasuryDto.AccountRequest r) {
		CompanyScope scope = CompanyScope.current();
		if (accounts.existsByCompanyIdAndCode(scope.companyId(), r.code())) {
			throw Errors.duplicateCode(r.code());
		}
		Long depotId = checkDepot(r.kind(), r.depotId());
		TreasuryAccount account = new TreasuryAccount(scope, r.kind());
		account.change(r.code(), r.name(), depotId, r.bankName(), r.accountNumber());
		accounts.saveAndFlush(account);
		return get(account.getId());
	}

	public TreasuryDto.Account update(long id, TreasuryDto.AccountRequest r) {
		TreasuryAccount account = find(id);
		if (!account.getKind().equals(r.kind())) {
			throw Errors.validation("kind", "ne peut pas changer");
		}
		if (accounts.existsByCompanyIdAndCodeAndIdNot(account.getCompanyId(), r.code(), id)) {
			throw Errors.duplicateCode(r.code());
		}
		Long depotId = checkDepot(r.kind(), r.depotId());
		if (account.isCash() && !java.util.Objects.equals(depotId, account.getDepotId())) {
			requireNoOpenSession(account);
		}
		account.change(r.code(), r.name(), depotId, r.bankName(), r.accountNumber());
		accounts.flush();
		return get(id);
	}

	public TreasuryDto.Account archive(long id) {
		TreasuryAccount account = find(id);
		requireNoOpenSession(account);
		BigDecimal balance = ledger.balance(id);
		if (balance.signum() != 0) {
			throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_BALANCE_NOT_ZERO",
					"Le solde du compte n'est pas nul : videz-le d'abord (virement).", Map.of("balance", balance));
		}
		account.archive();
		accounts.flush();
		return get(id);
	}

	public TreasuryDto.Account unarchive(long id) {
		TreasuryAccount account = find(id);
		account.unarchive();
		accounts.flush();
		return get(id);
	}

	private void requireNoOpenSession(TreasuryAccount account) {
		Optional<CashSession> open = sessions.findByCompanyIdAndTreasuryAccountIdAndStatus(account.getCompanyId(),
				account.getId(), CashSession.OPEN);
		if (open.isPresent()) {
			throw new ApiException(HttpStatus.CONFLICT, "CASH_SESSION_OPEN",
					"Une session de caisse est ouverte sur ce compte : clôturez-la d'abord.",
					Map.of("sessionId", open.get().getId()));
		}
	}

	/** CASH needs an active depot the user may use; BANK / CCP may have one. */
	private Long checkDepot(String kind, Long depotId) {
		if (depotId == null) {
			if (TreasuryAccount.CASH.equals(kind)) {
				throw Errors.validation("depotId", "obligatoire pour une caisse");
			}
			return null;
		}
		companies.requireActiveDepot(depotId, "depotId");
		DepotAccess.requireUsable(depotId, "depotId");
		return depotId;
	}

	// ---------- answers ----------

	private List<TreasuryDto.Account> dtos(List<TreasuryAccount> list) {
		if (list.isEmpty()) {
			return List.of();
		}
		List<Long> ids = list.stream().map(TreasuryAccount::getId).toList();
		Map<Long, BigDecimal> balances = new HashMap<>();
		Map<Long, Long> openSessions = new HashMap<>();
		long companyId = CompanyScope.current().companyId();
		jdbc.sql("""
				SELECT treasury_account_id, SUM(amount) AS balance FROM treasury_movement
				 WHERE company_id = :company AND treasury_account_id IN (:ids) GROUP BY treasury_account_id""")
			.param("company", companyId).param("ids", ids)
			.query((rs, i) -> balances.put(rs.getLong(1), rs.getBigDecimal(2))).list();
		jdbc.sql("""
				SELECT treasury_account_id, id FROM cash_session
				 WHERE company_id = :company AND treasury_account_id IN (:ids) AND status = 'OPEN'""")
			.param("company", companyId).param("ids", ids)
			.query((rs, i) -> openSessions.put(rs.getLong(1), rs.getLong(2))).list();
		Set<Long> depotIds = list.stream().map(TreasuryAccount::getDepotId).filter(java.util.Objects::nonNull)
			.collect(Collectors.toSet());
		Map<Long, DepotInfo> depots = companies.depots(depotIds);
		return list.stream()
			.map(a -> new TreasuryDto.Account(a.getId(), a.getCode(), a.getName(), a.getKind(), a.getDepotId(),
					a.getDepotId() == null ? null : depots.get(a.getDepotId()).code(), a.getBankName(),
					a.getAccountNumber(), a.getCurrency(), a.isActive(),
					balances.getOrDefault(a.getId(), BigDecimal.ZERO.setScale(2)), openSessions.get(a.getId()),
					a.getCreatedAt(), a.getUpdatedAt()))
			.toList();
	}

}
