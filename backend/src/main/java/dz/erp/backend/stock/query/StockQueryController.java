package dz.erp.backend.stock.query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.common.StockAccess;

import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET /api/stock/levels?depotId=&familyId=&belowMin=&q=&page=&size=         stock.view
 * GET /api/stock/products/{productId}/card?depotId=&from=&to=&page=&size=  stock.view (unitCost: + masterdata.cost.view)
 * GET /api/stock/valuation?depotId=&page=&size=                            stock.view + masterdata.cost.view
 * GET /api/stock/fefo?productId=&depotId=&quantity=                        stock.view
 * GET /api/stock/products/{productId}/lots?depotId=                        stock.view (lots with stock, FEFO order)
 * </pre>
 * Dates are yyyy-MM-dd (Algiers days, both included).
 */
@RestController
@RequestMapping("/api/stock")
class StockQueryController {

	/** Paging only (these lists have a fixed order). */
	private static final Map<String, String> NO_SORT = Map.of("default", "id");

	private final StockQueries queries;

	StockQueryController(StockQueries queries) {
		this.queries = queries;
	}

	@GetMapping("/levels")
	@PreAuthorize(StockAccess.VIEW)
	PageResponse<StockQueryDto.LevelItem> levels(@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) @Positive Long familyId,
			@RequestParam(required = false) Boolean belowMin,
			@RequestParam(required = false) @Size(max = FieldLimits.NAME) String q,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		Pageable pageable = paging(page, size);
		return queries.levels(new StockQueries.LevelFilter(depotId, familyId, Boolean.TRUE.equals(belowMin),
				Inputs.clean(q)), pageable.getPageNumber(), pageable.getPageSize());
	}

	@GetMapping("/products/{productId}/card")
	@PreAuthorize(StockAccess.VIEW)
	StockQueryDto.StockCard card(@PathVariable long productId,
			@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		Pageable pageable = paging(page, size);
		return queries.card(productId, depotId, from, to, pageable.getPageNumber(), pageable.getPageSize());
	}

	@GetMapping("/valuation")
	@PreAuthorize(StockAccess.VALUATION)
	StockQueryDto.Valuation valuation(@RequestParam(required = false) @Positive Long depotId,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
		Pageable pageable = paging(page, size);
		return queries.valuation(depotId, pageable.getPageNumber(), pageable.getPageSize());
	}

	@GetMapping("/fefo")
	@PreAuthorize(StockAccess.VIEW)
	StockQueryDto.Fefo fefo(@RequestParam @Positive long productId, @RequestParam @Positive long depotId,
			@RequestParam @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 3) BigDecimal quantity) {
		return queries.fefo(productId, depotId, quantity);
	}

	@GetMapping("/products/{productId}/lots")
	@PreAuthorize(StockAccess.VIEW)
	List<StockQueryDto.LotInDepot> lots(@PathVariable long productId, @RequestParam @Positive long depotId) {
		return queries.lotsInDepot(productId, depotId);
	}

	private static Pageable paging(Integer page, Integer size) {
		return PageRequests.of(page, size, null, NO_SORT, "default");
	}

}
