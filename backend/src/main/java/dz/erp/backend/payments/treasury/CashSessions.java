package dz.erp.backend.payments.treasury;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cash sessions (BLUEPRINT Group 6), permission treasury.cash_session:
 * <ul>
 *   <li>open: a CASH account (active, of a depot the user may use) with the cash found in the box; at most one OPEN
 *       session per account (409 CASH_SESSION_ALREADY_OPEN, also guarded by a unique index);</li>
 *   <li>while open, every movement of the box points to the session (payments in cash, counter sales, expenses,
 *       transfers);</li>
 *   <li>close: the counted amount; {@code expected = opening + the session's movements} is computed and frozen,
 *       {@code difference = counted - expected} is computed by the database; notes;</li>
 *   <li>report: the session's movements by kind and the counter sales paid in it.</li>
 * </ul>
 * A cash box = real cash (prompt 21): its balance (sum of its movements) is the cash in the box.
 * <ul>
 *   <li>open: the opening amount proposed is the balance (no amount in the request = the balance); another amount
 *       writes an "Écart de caisse (ouverture)" OTHER_IN / OTHER_OUT of the gap, so the balance = the opening amount;</li>
 *   <li>close: a non-zero difference writes an "Écart de caisse (clôture)" of the difference, so the balance = the
 *       cash counted;</li>
 *   <li>both adjustments are linked to the session (V17) and are NOT part of
 *       {@code expected = opening + the session's other movements} (nor of the report's totals by kind).</li>
 * </ul>
 */
@Service
@Transactional
public class CashSessions {

	static final String OPENING_LABEL = "Écart de caisse (ouverture)";

	static final String CLOSING_LABEL = "Écart de caisse (clôture)";

	private final CashSessionRepository sessions;

	private final TreasuryAccounts accounts;

	private final CompanyDirectory companies;

	private final SalesReceivables receivables;

	private final EntityManager entityManager;

	private final JdbcClient jdbc;

	private final TreasuryLedger ledger;

	private final AuditTrail audit;

	CashSessions(CashSessionRepository sessions, TreasuryAccounts accounts, CompanyDirectory companies,
			SalesReceivables receivables, EntityManager entityManager, JdbcClient jdbc, TreasuryLedger ledger, AuditTrail audit) {
		this.audit = audit;
		this.ledger = ledger;
		this.sessions = sessions;
		this.accounts = accounts;
		this.companies = companies;
		this.receivables = receivables;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
	}

	public TreasuryDto.Session open(TreasuryDto.OpenSessionRequest r) {
		TreasuryAccount account = accounts.requireUsable(r.accountId(), "accountId");
		if (!account.isCash()) {
			throw Errors.validation("accountId", "doit être une caisse (CASH)");
		}
		sessions.findByCompanyIdAndTreasuryAccountIdAndStatus(account.getCompanyId(), account.getId(), CashSession.OPEN)
			.ifPresent(open -> {
				throw alreadyOpen(open.getId());
			});
		// the box balance = the cash that should be in it; another amount typed → an adjustment, so balance = opening
		BigDecimal balance = ledger.balance(account.getId());
		BigDecimal opening = r.openingAmount() != null ? r.openingAmount() : balance.max(BigDecimal.ZERO);
		CashSession session = sessions.saveAndFlush(new CashSession(CompanyScope.current(), account.getId(),
				opening, currentUserId(), r.notes()));
		BigDecimal gap = opening.subtract(balance);
		if (gap.signum() != 0) {
			session.openingAdjustment(ledger.postAdjustment(account, gap, OPENING_LABEL).id());
			sessions.flush();
		}
		audit.record("cash_session", session.getId(), "CASH_SESSION_OPEN", null, AuditTrail.values("accountId",
				account.getId(), "accountCode", account.getCode(), "balance", balance, "openingAmount", opening,
				"difference", gap));
		return dto(session, account);
	}

	/** The open session of a cash box; 404 NO_OPEN_CASH_SESSION when there is none. */
	@Transactional(readOnly = true)
	public TreasuryDto.Session current(long accountId) {
		TreasuryAccount account = accounts.find(accountId);
		CashSession session = sessions.findByCompanyIdAndTreasuryAccountIdAndStatus(account.getCompanyId(),
				accountId, CashSession.OPEN)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_OPEN_CASH_SESSION",
					"Aucune session de caisse ouverte sur " + account.getCode() + ".",
					Map.of("treasuryAccountId", accountId)));
		return dto(session, account);
	}

	/** Sessions, newest first; only of the cash boxes the user may see. */
	@Transactional(readOnly = true)
	public PageResponse<TreasuryDto.Session> list(Long accountId, String status, int page, int size) {
		long companyId = CompanyScope.current().companyId();
		Specification<CashSession> spec = Specs.inCompany(companyId);
		if (accountId != null) {
			accounts.find(accountId);
			spec = spec.and((root, q, cb) -> cb.equal(root.get("treasuryAccountId"), accountId));
		}
		else {
			List<Long> visible = accounts.list(TreasuryAccount.CASH, dz.erp.backend.shared.persistence.ArchiveFilter.ALL)
				.stream().map(TreasuryDto.Account::id).toList();
			spec = spec.and((root, q, cb) -> visible.isEmpty() ? cb.disjunction()
					: root.get("treasuryAccountId").in(visible));
		}
		if (status != null) {
			spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
		}
		Page<CashSession> found = sessions.findAll(spec,
				PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "openedAt").and(Sort.by("id"))));
		Map<Long, TreasuryAccount> byId = accounts.byIds(
				found.getContent().stream().map(CashSession::getTreasuryAccountId).collect(Collectors.toSet()));
		return PageResponse.of(found, s -> dto(s, byId.get(s.getTreasuryAccountId())));
	}

	/** The session and its report (movements by kind, counter sales). */
	@Transactional(readOnly = true)
	public TreasuryDto.SessionReport report(long id) {
		CashSession session = find(id);
		TreasuryAccount account = accounts.byId(session.getTreasuryAccountId());
		List<TreasuryDto.Movement> movements = jdbc.sql(TreasuryMovements.MOVEMENT_SELECT + " " + """
				 WHERE m.company_id = :company AND m.cash_session_id = :session ORDER BY m.movement_date, m.id""")
			.param("company", session.getCompanyId()).param("session", id)
			.query(TreasuryMovements::row).list();

		// the cash adjustments are listed, but not part of the totals (expected = opening + the other movements)
		Map<String, List<TreasuryDto.Movement>> byKind = movements.stream()
			.filter(m -> m.adjustment() == null)
			.collect(Collectors.groupingBy(TreasuryDto.Movement::kind, java.util.TreeMap::new, Collectors.toList()));
		List<TreasuryDto.KindTotal> kinds = new ArrayList<>();
		byKind.forEach((kind, list) -> kinds.add(new TreasuryDto.KindTotal(kind, list.size(),
				list.stream().map(TreasuryDto.Movement::amount).reduce(BigDecimal.ZERO, BigDecimal::add))));
		BigDecimal total = movements.stream().filter(m -> m.adjustment() == null).map(TreasuryDto.Movement::amount)
			.reduce(BigDecimal.ZERO, BigDecimal::add);
		return new TreasuryDto.SessionReport(dto(session, account), kinds, total, cashSales(id), movements);
	}

	public TreasuryDto.Session close(long id, TreasuryDto.CloseSessionRequest r) {
		CashSession session = sessions.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		TreasuryAccount account = accounts.byId(session.getTreasuryAccountId());
		if (!TreasuryAccounts.visible(account)) {
			throw Errors.notFound();
		}
		if (!session.isOpen()) {
			throw new ApiException(HttpStatus.CONFLICT, "CASH_SESSION_CLOSED", "Cette session de caisse est déjà clôturée.",
					Map.of("sessionId", id));
		}
		// FOR UPDATE above waits for the movements being written in the session (they hold FOR SHARE on it)
		BigDecimal expected = session.getOpeningAmount().add(movementsTotal(id));
		BigDecimal difference = r.countedAmount().subtract(expected);
		if (difference.signum() != 0) {
			// written while the session is still open (the ledger needs it): balance = the cash counted
			session.closingAdjustment(ledger.postAdjustment(account, difference, CLOSING_LABEL).id());
		}
		session.close(expected, r.countedAmount(), currentUserId(), r.notes());
		sessions.flush();
		entityManager.refresh(session);                      // difference is computed by the database
		audit.record("cash_session", session.getId(), "CASH_SESSION_CLOSE", AuditTrail.values("status", "OPEN"),
				AuditTrail.values("accountId", account.getId(), "accountCode", account.getCode(), "openingAmount",
						session.getOpeningAmount(), "expectedAmount", expected, "countedAmount", r.countedAmount(),
						"difference", difference, "status", "CLOSED"));
		return dto(session, account);
	}

	/** The cash boxes the user may work on (active, of the user's depots), with their open session. */
	@Transactional(readOnly = true)
	public List<TreasuryDto.CashAccount> cashAccounts() {
		List<TreasuryDto.Account> list = accounts.list(TreasuryAccount.CASH,
				dz.erp.backend.shared.persistence.ArchiveFilter.ACTIVE);
		Set<Long> depots = list.stream().map(TreasuryDto.Account::depotId).collect(Collectors.toSet());
		Map<Long, CompanyDirectory.DepotInfo> depotInfos = companies.depots(depots);
		Map<Long, TreasuryAccount> byId = accounts.byIds(list.stream().map(TreasuryDto.Account::id).toList());
		return list.stream().map(a -> new TreasuryDto.CashAccount(a.id(), a.code(), a.name(), a.depotId(),
				depotInfos.get(a.depotId()).code(), a.balance(), a.openSessionId() == null ? null
						: dto(sessions.findByIdAndCompanyId(a.openSessionId(), CompanyScope.current().companyId())
							.orElseThrow(), byId.get(a.id()))))
			.toList();
	}

	private CashSession find(long id) {
		CashSession session = sessions.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		if (!TreasuryAccounts.visible(accounts.byId(session.getTreasuryAccountId()))) {
			throw Errors.notFound();
		}
		return session;
	}

	/** The session's movements, without its two cash adjustments (see the class comment). */
	private BigDecimal movementsTotal(long sessionId) {
		return jdbc.sql("SELECT COALESCE(SUM(m.amount), 0) FROM treasury_movement m"
				+ " JOIN cash_session s ON s.company_id = m.company_id AND s.id = m.cash_session_id"
				+ " WHERE m.company_id = ? AND m.cash_session_id = ?"
				+ " AND m.id IS DISTINCT FROM s.opening_movement_id AND m.id IS DISTINCT FROM s.closing_movement_id")
			.params(CompanyScope.current().companyId(), sessionId)
			.query(BigDecimal.class)
			.single();
	}

	private BigDecimal movementAmount(Long movementId) {
		if (movementId == null) {
			return null;
		}
		return jdbc.sql("SELECT amount FROM treasury_movement WHERE company_id = ? AND id = ?")
			.params(CompanyScope.current().companyId(), movementId)
			.query(BigDecimal.class)
			.single();
	}

	/**
	 * Counter sales paid in cash in this session: the PAYMENT_IN movements of the session (not reversed) whose payment
	 * is allocated to a counter-sale invoice (the sales module says which invoices are counter sales).
	 */
	private TreasuryDto.CountTotal cashSales(long sessionId) {
		record Paid(long paymentId, long invoiceId, BigDecimal amount) {
		}
		List<Paid> paid = jdbc.sql("""
				SELECT m.payment_id, a.sales_document_id, m.amount
				  FROM treasury_movement m
				  JOIN payment_allocation a ON a.company_id = m.company_id AND a.payment_id = m.payment_id
				 WHERE m.company_id = :company AND m.cash_session_id = :session AND m.kind = 'PAYMENT_IN'
				   AND m.reversal_of_movement_id IS NULL AND a.sales_document_id IS NOT NULL
				   AND NOT EXISTS (SELECT 1 FROM treasury_movement r WHERE r.reversal_of_movement_id = m.id)""")
			.param("company", CompanyScope.current().companyId()).param("session", sessionId)
			.query((rs, i) -> new Paid(rs.getLong(1), rs.getLong(2), rs.getBigDecimal(3))).list();
		Set<Long> counterInvoices = receivables.invoices(paid.stream().map(Paid::invoiceId).toList()).stream()
			.filter(SalesReceivables.InvoiceInfo::counterSale).map(SalesReceivables.InvoiceInfo::id)
			.collect(Collectors.toSet());
		Map<Long, BigDecimal> byPayment = new java.util.LinkedHashMap<>();
		paid.stream().filter(p -> counterInvoices.contains(p.invoiceId()))
			.forEach(p -> byPayment.putIfAbsent(p.paymentId(), p.amount()));
		return new TreasuryDto.CountTotal(byPayment.size(),
				byPayment.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
	}

	private TreasuryDto.Session dto(CashSession s, TreasuryAccount account) {
		BigDecimal expected = s.isOpen() ? s.getOpeningAmount().add(movementsTotal(s.getId())) : s.getExpectedAmount();
		return new TreasuryDto.Session(s.getId(), s.getTreasuryAccountId(), account.getCode(), account.getName(),
				account.getDepotId(), s.getStatus(), s.getOpenedAt(), s.getOpenedBy(), s.getOpeningAmount(), expected,
				s.getClosedAt(), s.getClosedBy(), s.getCountedAmount(), s.getDifference(), s.getNotes(),
				movementAmount(s.getOpeningMovementId()), movementAmount(s.getClosingMovementId()));
	}

	static ApiException alreadyOpen(Long sessionId) {
		return new ApiException(HttpStatus.CONFLICT, "CASH_SESSION_ALREADY_OPEN",
				"Une session est déjà ouverte sur cette caisse.",
				sessionId == null ? Map.of() : Map.of("sessionId", sessionId));
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

}
