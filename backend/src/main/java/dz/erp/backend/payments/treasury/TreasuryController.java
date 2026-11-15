package dz.erp.backend.payments.treasury;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET  /api/treasury/accounts?kind=&status=active|archived|all        accounts + balances     treasury.view
 * GET  /api/treasury/accounts/{id}                                                            treasury.view
 * POST /api/treasury/accounts  → 201                                                          treasury.edit
 * PUT  /api/treasury/accounts/{id}                                                            treasury.edit
 * POST /api/treasury/accounts/{id}/archive | /unarchive                                       treasury.edit
 * GET  /api/treasury/accounts/{id}/movements?from=&to=&page=&size=     newest first           treasury.view
 * POST /api/treasury/movements  {accountId, kind EXPENSE|OTHER_IN|OTHER_OUT, amount, label} → 201
 *                                         treasury.edit, or treasury.cash_session on a cash box
 * POST /api/treasury/movements/{id}/cancel  {reason}   reversal(s): both legs of a transfer   treasury.edit
 * POST /api/treasury/transfers  {fromAccountId, toAccountId, amount, label} → 201             treasury.edit
 * GET  /api/treasury/cash-accounts         the user's cash boxes + their open session  treasury.view or .cash_session
 * GET  /api/treasury/counter-bank-accounts active BANK / CCP {id, code, name} for CARD / TRANSFER   sales.counter
 * POST /api/treasury/cash-sessions  {accountId, openingAmount, notes} → 201                   treasury.cash_session
 * GET  /api/treasury/cash-sessions?accountId=&status=OPEN|CLOSED&page=&size=        treasury.view or .cash_session
 * GET  /api/treasury/cash-sessions/current?accountId=   404 NO_OPEN_CASH_SESSION     treasury.view or .cash_session
 * GET  /api/treasury/cash-sessions/{id}    session + report                          treasury.view or .cash_session
 * POST /api/treasury/cash-sessions/{id}/close  {countedAmount, notes}                         treasury.cash_session
 * </pre>
 */
@RestController
@RequestMapping("/api/treasury")
class TreasuryController {

	private final TreasuryAccounts accounts;

	private final TreasuryMovements movements;

	private final CashSessions sessions;

	TreasuryController(TreasuryAccounts accounts, TreasuryMovements movements, CashSessions sessions) {
		this.accounts = accounts;
		this.movements = movements;
		this.sessions = sessions;
	}

	@GetMapping("/accounts")
	@PreAuthorize(TreasuryAccess.VIEW)
	List<TreasuryDto.Account> accounts(@RequestParam(required = false) @Pattern(regexp = "CASH|BANK|CCP") String kind,
			@RequestParam(required = false) String status) {
		return accounts.list(kind, ArchiveFilter.parse(status));
	}

	@GetMapping("/accounts/{id}")
	@PreAuthorize(TreasuryAccess.VIEW)
	TreasuryDto.Account account(@PathVariable long id) {
		return accounts.get(id);
	}

	@PostMapping("/accounts")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Account create(@Valid @RequestBody TreasuryDto.AccountRequest body) {
		return accounts.create(body);
	}

	@PutMapping("/accounts/{id}")
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Account update(@PathVariable long id, @Valid @RequestBody TreasuryDto.AccountRequest body) {
		return accounts.update(id, body);
	}

	@PostMapping("/accounts/{id}/archive")
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Account archive(@PathVariable long id) {
		return accounts.archive(id);
	}

	@PostMapping("/accounts/{id}/unarchive")
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Account unarchive(@PathVariable long id) {
		return accounts.unarchive(id);
	}

	@GetMapping("/accounts/{id}/movements")
	@PreAuthorize(TreasuryAccess.VIEW)
	PageResponse<TreasuryDto.Movement> history(@PathVariable long id,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		Pageable p = PageRequests.of(page, size, null, java.util.Map.of("id", "id"), "id");
		return movements.history(id, from, to, p.getPageNumber(), p.getPageSize());
	}

	@PostMapping("/movements")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(TreasuryAccess.MOVEMENT)
	TreasuryDto.Movement movement(@Valid @RequestBody TreasuryDto.MovementRequest body) {
		return movements.record(body);
	}

	@PostMapping("/movements/{id}/cancel")
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Cancelled cancelMovement(@PathVariable long id, @Valid @RequestBody TreasuryDto.CancelRequest body) {
		return movements.cancel(id, body.reason());
	}

	@PostMapping("/transfers")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(TreasuryAccess.EDIT)
	TreasuryDto.Transfer transfer(@Valid @RequestBody TreasuryDto.TransferRequest body) {
		return movements.transfer(body);
	}

	@GetMapping("/cash-accounts")
	@PreAuthorize(TreasuryAccess.VIEW_OR_CASH_SESSION)
	List<TreasuryDto.CashAccount> cashAccounts() {
		return sessions.cashAccounts();
	}

	@GetMapping("/counter-bank-accounts")
	@PreAuthorize(TreasuryAccess.COUNTER_SALE)
	List<TreasuryDto.CounterBankAccount> counterBankAccounts() {
		return accounts.activeBankAccounts().stream()
			.map(a -> new TreasuryDto.CounterBankAccount(a.getId(), a.getCode(), a.getName()))
			.toList();
	}

	@PostMapping("/cash-sessions")
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(TreasuryAccess.CASH_SESSION)
	TreasuryDto.Session open(@Valid @RequestBody TreasuryDto.OpenSessionRequest body) {
		return sessions.open(body);
	}

	@GetMapping("/cash-sessions")
	@PreAuthorize(TreasuryAccess.VIEW_OR_CASH_SESSION)
	PageResponse<TreasuryDto.Session> sessions(@RequestParam(required = false) @Positive Long accountId,
			@RequestParam(required = false) @Pattern(regexp = "OPEN|CLOSED") String status,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		Pageable p = PageRequests.of(page, size, null, java.util.Map.of("id", "id"), "id");
		return sessions.list(accountId, status, p.getPageNumber(), p.getPageSize());
	}

	@GetMapping("/cash-sessions/current")
	@PreAuthorize(TreasuryAccess.VIEW_OR_CASH_SESSION)
	TreasuryDto.Session current(@RequestParam @Positive long accountId) {
		return sessions.current(accountId);
	}

	@GetMapping("/cash-sessions/{id}")
	@PreAuthorize(TreasuryAccess.VIEW_OR_CASH_SESSION)
	TreasuryDto.SessionReport session(@PathVariable long id) {
		return sessions.report(id);
	}

	@PostMapping("/cash-sessions/{id}/close")
	@PreAuthorize(TreasuryAccess.CASH_SESSION)
	TreasuryDto.Session close(@PathVariable long id, @Valid @RequestBody TreasuryDto.CloseSessionRequest body) {
		return sessions.close(id, body);
	}

}
