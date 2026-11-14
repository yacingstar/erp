package dz.erp.backend.stock.count;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.common.StockAccess;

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
 * GET    /api/stock/counts?kind=&status=&depotId=&q=&page=&size=&sort=   stock.view
 * GET    /api/stock/counts/{id}                                          stock.view (unitCost: + masterdata.cost.view)
 * POST   /api/stock/counts              draft → 201                      stock.count (INITIAL: + masterdata.cost.view)
 * PUT    /api/stock/counts/{id}         draft only                       stock.count (INITIAL: + masterdata.cost.view)
 * DELETE /api/stock/counts/{id}         draft only → 204                 stock.count
 * POST   /api/stock/counts/{id}/validate                                 stock.count
 * </pre>
 * No cancel: a wrong count is corrected by a new count.
 */
@RestController
@RequestMapping("/api/stock/counts")
class InventoryCountController {

	private final InventoryCountService service;

	InventoryCountController(InventoryCountService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(StockAccess.VIEW)
	PageResponse<InventoryCountDto.ListItem> list(
			@RequestParam(required = false) @Pattern(regexp = "INITIAL|COUNT") String kind,
			@RequestParam(required = false) @Pattern(regexp = "DRAFT|VALIDATED") String status,
			@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return service.list(new InventoryCountService.Filter(kind, status, depotId, Inputs.clean(q)),
				PageRequests.of(page, size, sort, InventoryCountService.SORTABLE, "docDate,desc"));
	}

	@GetMapping("/{id}")
	@PreAuthorize(StockAccess.VIEW)
	InventoryCountDto.Detail get(@PathVariable long id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(StockAccess.COUNT)
	InventoryCountDto.Detail create(@Valid @RequestBody InventoryCountDto.Request body) {
		return service.create(body);
	}

	@PutMapping("/{id}")
	@PreAuthorize(StockAccess.COUNT)
	InventoryCountDto.Detail update(@PathVariable long id, @Valid @RequestBody InventoryCountDto.Request body) {
		return service.update(id, body);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(StockAccess.COUNT)
	void delete(@PathVariable long id) {
		service.delete(id);
	}

	@PostMapping("/{id}/validate")
	@PreAuthorize(StockAccess.COUNT)
	InventoryCountDto.Detail validate(@PathVariable long id) {
		return service.validate(id);
	}

}
