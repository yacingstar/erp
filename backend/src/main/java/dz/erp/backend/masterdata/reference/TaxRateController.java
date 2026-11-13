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
 * <pre>
 * GET  /api/masterdata/tax-rates?status=active|archived|all&q=   list (not paged)     masterdata.view
 * GET  /api/masterdata/tax-rates/{id}                                                   masterdata.view
 * POST /api/masterdata/tax-rates                {code,name,rate} → 201                  masterdata.edit
 * PUT  /api/masterdata/tax-rates/{id}           {code,name,rate}                        masterdata.edit
 * POST /api/masterdata/tax-rates/{id}/archive   (IN_USE if active products use it)      masterdata.edit
 * POST /api/masterdata/tax-rates/{id}/unarchive                                         masterdata.edit
 * </pre>
 * The controller only translates HTTP ↔ Java; the rules are in {@link TaxRateService}.
 */
@RestController
@RequestMapping("/api/masterdata/tax-rates")
class TaxRateController {

	private final TaxRateService service;

	TaxRateController(TaxRateService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(MasterDataAccess.VIEW)
	List<TaxRateDto.Response> list(@RequestParam(required = false) String status,
			@RequestParam(required = false) String q) {
		return service.list(ArchiveFilter.parse(status), Inputs.clean(q)).stream().map(TaxRateDto.Response::of).toList();
	}

	@GetMapping("/{id}")
	@PreAuthorize(MasterDataAccess.VIEW)
	TaxRateDto.Response get(@PathVariable long id) {
		return TaxRateDto.Response.of(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(MasterDataAccess.EDIT)
	TaxRateDto.Response create(@Valid @RequestBody TaxRateDto.Request body) {
		return TaxRateDto.Response.of(service.create(body));
	}

	@PutMapping("/{id}")
	@PreAuthorize(MasterDataAccess.EDIT)
	TaxRateDto.Response update(@PathVariable long id, @Valid @RequestBody TaxRateDto.Request body) {
		return TaxRateDto.Response.of(service.update(id, body));
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(MasterDataAccess.EDIT)
	TaxRateDto.Response archive(@PathVariable long id) {
		return TaxRateDto.Response.of(service.archive(id));
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(MasterDataAccess.EDIT)
	TaxRateDto.Response unarchive(@PathVariable long id) {
		return TaxRateDto.Response.of(service.unarchive(id));
	}

}
