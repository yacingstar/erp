package dz.erp.backend.payments.opening;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * GET    /api/payments/opening-balances?partnerType=CUSTOMER|SUPPLIER&partnerId=&page=&size=   treasury.view or payments.view
 * GET    /api/payments/opening-balances/{id}                                                treasury.view or payments.view
 * POST   /api/payments/opening-balances  {customerId | supplierId, balanceDate, amount, notes} → 201   treasury.edit
 * PUT    /api/payments/opening-balances/{id}  {balanceDate, amount, notes}                            treasury.edit
 * DELETE /api/payments/opening-balances/{id}  (no allocation) → 204                                   treasury.edit
 * </pre>
 * The import of customers / suppliers (columns "Solde initial", "Date solde initial") also writes them.
 */
@RestController
@RequestMapping("/api/payments/opening-balances")
class OpeningBalanceController {

	static final String VIEW = "hasAuthority('treasury.view') or hasAuthority('payments.view')";

	static final String EDIT = "hasAuthority('treasury.edit')";

	private final OpeningBalances service;

	OpeningBalanceController(OpeningBalances service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(VIEW)
	PageResponse<OpeningBalanceDto.Detail> list(
			@RequestParam(required = false) @Pattern(regexp = "CUSTOMER|SUPPLIER") String partnerType,
			@RequestParam(required = false) @Positive Long partnerId, @RequestParam(required = false) Integer page,
			@RequestParam(required = false) Integer size) {
		return service.list(partnerType, partnerId,
				PageRequests.of(page, size, null, java.util.Map.of("balanceDate", "balanceDate"), "balanceDate"));
	}

	@GetMapping("/{id}")
	@PreAuthorize(VIEW)
	OpeningBalanceDto.Detail get(@PathVariable long id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(EDIT)
	OpeningBalanceDto.Detail create(@Valid @RequestBody OpeningBalanceDto.CreateRequest body) {
		return service.create(body);
	}

	@PutMapping("/{id}")
	@PreAuthorize(EDIT)
	OpeningBalanceDto.Detail update(@PathVariable long id, @Valid @RequestBody OpeningBalanceDto.UpdateRequest body) {
		return service.update(id, body);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(EDIT)
	void delete(@PathVariable long id) {
		service.delete(id);
	}

}
