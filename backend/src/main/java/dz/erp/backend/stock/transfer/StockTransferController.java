package dz.erp.backend.stock.transfer;

import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.common.StockAccess;

import org.springframework.format.annotation.DateTimeFormat;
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
 * GET    /api/stock/transfers?status=&depotId=&from=&to=&q=&page=&size=&sort=   stock.view
 * GET    /api/stock/transfers/{id}                                               stock.view
 * POST   /api/stock/transfers                 draft → 201                        stock.transfer
 * PUT    /api/stock/transfers/{id}            draft only (whole draft)           stock.transfer
 * DELETE /api/stock/transfers/{id}            draft only → 204                   stock.transfer
 * POST   /api/stock/transfers/{id}/validate                                      stock.transfer
 * POST   /api/stock/transfers/{id}/cancel     {reason}                           stock.transfer
 * </pre>
 * Sort: docDate (default, newest first), number, createdAt.
 */
@RestController
@RequestMapping("/api/stock/transfers")
class StockTransferController {

	private final StockTransferService service;

	StockTransferController(StockTransferService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(StockAccess.VIEW)
	PageResponse<StockTransferDto.ListItem> list(
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|VALIDATED|CANCELLED") String status,
			@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return service.list(new StockTransferService.Filter(status, depotId, from, to, Inputs.clean(q)),
				PageRequests.of(page, size, sort, StockTransferService.SORTABLE, "docDate,desc"));
	}

	@GetMapping("/{id}")
	@PreAuthorize(StockAccess.VIEW)
	StockTransferDto.Detail get(@PathVariable long id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(StockAccess.TRANSFER)
	StockTransferDto.Detail create(@Valid @RequestBody StockTransferDto.Request body) {
		return service.create(body);
	}

	@PutMapping("/{id}")
	@PreAuthorize(StockAccess.TRANSFER)
	StockTransferDto.Detail update(@PathVariable long id, @Valid @RequestBody StockTransferDto.Request body) {
		return service.update(id, body);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(StockAccess.TRANSFER)
	void delete(@PathVariable long id) {
		service.delete(id);
	}

	@PostMapping("/{id}/validate")
	@PreAuthorize(StockAccess.TRANSFER)
	StockTransferDto.Detail validate(@PathVariable long id) {
		return service.validate(id);
	}

	@PostMapping("/{id}/cancel")
	@PreAuthorize(StockAccess.TRANSFER)
	StockTransferDto.Detail cancel(@PathVariable long id, @Valid @RequestBody StockTransferDto.CancelRequest body) {
		return service.cancel(id, body.reason());
	}

}
