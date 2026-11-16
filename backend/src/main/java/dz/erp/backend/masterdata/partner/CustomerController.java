package dz.erp.backend.masterdata.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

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

/**
 * <pre>
 * GET  /api/masterdata/customers?q=&status=&wilaya=&priceLevelId=&page=&size=&sort=   masterdata.view
 * GET  /api/masterdata/customers/{id}                                                  masterdata.view
 * POST /api/masterdata/customers  → 201                                                masterdata.edit
 * PUT  /api/masterdata/customers/{id}                                                  masterdata.edit
 * POST /api/masterdata/customers/{id}/archive | /unarchive  (COMPTOIR: never archived) masterdata.edit
 * </pre>
 * q searches code, name, phone and phone 2. Sort: code (default), name, wilaya, createdAt, updatedAt.
 */
@RestController
@RequestMapping("/api/masterdata/customers")
class CustomerController {

	private final CustomerService service;

	CustomerController(CustomerService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	PageResponse<PartnerDto.ListItem> list(@RequestParam(required = false) String q,
			@RequestParam(required = false) String status, @RequestParam(required = false) String wilaya,
			@RequestParam(required = false) @Positive Long priceLevelId, @RequestParam(required = false) Integer page,
			@RequestParam(required = false) Integer size, @RequestParam(required = false) String sort) {
		return service.list(
				new CustomerService.Filter(Inputs.clean(q), ArchiveFilter.parse(status), Inputs.clean(wilaya),
						priceLevelId),
				PageRequests.of(page, size, sort, PartnerSearch.SORTABLE, "code"));
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	PartnerDto.CustomerDetail get(@PathVariable long id) {
		return PartnerDto.CustomerDetail.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.CustomerDetail create(@Valid @RequestBody PartnerDto.CustomerRequest body) {
		return PartnerDto.CustomerDetail.of(service.create(body.fields(), body.terms()));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.CustomerDetail update(@PathVariable long id, @Valid @RequestBody PartnerDto.CustomerRequest body) {
		return PartnerDto.CustomerDetail.of(service.update(id, body.fields(), body.terms(), body.version()));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.CustomerDetail archive(@PathVariable long id) {
		return PartnerDto.CustomerDetail.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	PartnerDto.CustomerDetail unarchive(@PathVariable long id) {
		return PartnerDto.CustomerDetail.of(service.unarchive(id));
	}

}
