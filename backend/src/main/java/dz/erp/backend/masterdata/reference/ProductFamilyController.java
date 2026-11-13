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
 * Same endpoints as {@link TaxRateController}, under /api/masterdata/families ({name,parentId}), plus
 * {@code GET /api/masterdata/families/tree?status=} (nested children).
 */
@RestController
@RequestMapping("/api/masterdata/families")
class ProductFamilyController {

	private final ProductFamilyService service;

	ProductFamilyController(ProductFamilyService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	List<ProductFamilyDto.Response> list(@RequestParam(required = false) String status,
			@RequestParam(required = false) String q) {
		return service.list(ArchiveFilter.parse(status), Inputs.clean(q)).stream()
			.map(ProductFamilyDto.Response::of)
			.toList();
	}

	@GetMapping("/tree")
	@PreAuthorize(MasterDataAccess.VIEW)
	List<ProductFamilyDto.Node> tree(@RequestParam(required = false) String status) {
		return service.tree(ArchiveFilter.parse(status));
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	ProductFamilyDto.Response get(@PathVariable long id) {
		return ProductFamilyDto.Response.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductFamilyDto.Response create(@Valid @RequestBody ProductFamilyDto.Request body) {
		return ProductFamilyDto.Response.of(service.create(body));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductFamilyDto.Response update(@PathVariable long id, @Valid @RequestBody ProductFamilyDto.Request body) {
		return ProductFamilyDto.Response.of(service.update(id, body));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductFamilyDto.Response archive(@PathVariable long id) {
		return ProductFamilyDto.Response.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	ProductFamilyDto.Response unarchive(@PathVariable long id) {
		return ProductFamilyDto.Response.of(service.unarchive(id));
	}

}
