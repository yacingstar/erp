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
 * Same endpoints as {@link TaxRateController}, under /api/masterdata/units ({code,nameFr,nameAr}).
 * Archive: IN_USE while active products have it as base unit.
 */
@RestController
@RequestMapping("/api/masterdata/units")
class UnitController {

	private final UnitService service;

	UnitController(UnitService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	List<UnitDto.Response> list(@RequestParam(required = false) String status,
			@RequestParam(required = false) String q) {
		return service.list(ArchiveFilter.parse(status), Inputs.clean(q)).stream().map(UnitDto.Response::of).toList();
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	UnitDto.Response get(@PathVariable long id) {
		return UnitDto.Response.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	UnitDto.Response create(@Valid @RequestBody UnitDto.Request body) {
		return UnitDto.Response.of(service.create(body));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	UnitDto.Response update(@PathVariable long id, @Valid @RequestBody UnitDto.Request body) {
		return UnitDto.Response.of(service.update(id, body));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	UnitDto.Response archive(@PathVariable long id) {
		return UnitDto.Response.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	UnitDto.Response unarchive(@PathVariable long id) {
		return UnitDto.Response.of(service.unarchive(id));
	}

}
