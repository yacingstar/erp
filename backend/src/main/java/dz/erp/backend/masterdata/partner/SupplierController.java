package dz.erp.backend.masterdata.partner;

import jakarta.validation.Valid;

import dz.erp.backend.masterdata.common.MasterDataAccess;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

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

/** Same endpoints as {@link CustomerController}, under /api/masterdata/suppliers (no priceLevelId filter). */
@RestController
@RequestMapping("/api/masterdata/suppliers")
class SupplierController {

	private final SupplierService service;

	SupplierController(SupplierService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	PageResponse<PartnerDto.ListItem> list(@RequestParam(required = false) String q,
			@RequestParam(required = false) String status, @RequestParam(required = false) String wilaya,
			@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
			@RequestParam(required = false) String sort) {
		return service.list(new SupplierService.Filter(Inputs.clean(q), ArchiveFilter.parse(status), Inputs.clean(wilaya)),
				PageRequests.of(page, size, sort, PartnerSearch.SORTABLE, "code"));
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	PartnerDto.SupplierDetail get(@PathVariable long id) {
		return PartnerDto.SupplierDetail.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.SupplierDetail create(@Valid @RequestBody PartnerDto.SupplierRequest body) {
		return PartnerDto.SupplierDetail.of(service.create(body.fields()));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.SupplierDetail update(@PathVariable long id, @Valid @RequestBody PartnerDto.SupplierRequest body) {
		return PartnerDto.SupplierDetail.of(service.update(id, body.fields(), body.version()));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.SupplierDetail archive(@PathVariable long id) {
		return PartnerDto.SupplierDetail.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.SupplierDetail unarchive(@PathVariable long id) {
		return PartnerDto.SupplierDetail.of(service.unarchive(id));
	}

}
