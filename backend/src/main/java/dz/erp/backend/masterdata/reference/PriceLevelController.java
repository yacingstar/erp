package dz.erp.backend.masterdata.reference;

import java.util.List;

import jakarta.validation.Valid;

import dz.erp.backend.masterdata.common.MasterDataAccess;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.web.Inputs;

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
 * Same endpoints as {@link TaxRateController}, under /api/masterdata/price-levels ({name,sortOrder,isDefault}),
 * sorted by sortOrder then name. Changing levels is a master-data edit (masterdata.edit); changing the PRICES
 * themselves needs masterdata.prices.edit.
 */
@RestController
@RequestMapping("/api/masterdata/price-levels")
class PriceLevelController {

	private final PriceLevelService service;

	PriceLevelController(PriceLevelService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	List<PriceLevelDto.Response> list(@RequestParam(required = false) String status,
			@RequestParam(required = false) String q) {
		return service.list(ArchiveFilter.parse(status), Inputs.clean(q)).stream()
			.map(PriceLevelDto.Response::of)
			.toList();
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	PriceLevelDto.Response get(@PathVariable long id) {
		return PriceLevelDto.Response.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	PriceLevelDto.Response create(@Valid @RequestBody PriceLevelDto.Request body) {
		return PriceLevelDto.Response.of(service.create(body));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	PriceLevelDto.Response update(@PathVariable long id, @Valid @RequestBody PriceLevelDto.Request body) {
		return PriceLevelDto.Response.of(service.update(id, body));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PriceLevelDto.Response archive(@PathVariable long id) {
		return PriceLevelDto.Response.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PriceLevelDto.Response unarchive(@PathVariable long id) {
		return PriceLevelDto.Response.of(service.unarchive(id));
	}

}
