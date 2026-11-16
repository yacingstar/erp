package dz.erp.backend.platform.settings;

import java.util.List;

import jakarta.validation.Valid;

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
 * GET  /api/settings/depots?status=&q=          list (not paged)                 platform.settings.view or edit
 * GET  /api/settings/depots/{id}                                                 platform.settings.view or edit
 * POST /api/settings/depots   {code,name,address,wilaya,phone} → 201             platform.settings.edit
 * PUT  /api/settings/depots/{id}                                                 platform.settings.edit
 * POST /api/settings/depots/{id}/archive  (LAST_ACTIVE_DEPOT) | /unarchive       platform.settings.edit
 * </pre>
 */
@RestController
@RequestMapping("/api/settings/depots")
class DepotController {

	private final DepotService service;

	DepotController(DepotService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(SettingsAccess.VIEW)
	List<DepotDto.Response> list(@RequestParam(required = false) String status,
			@RequestParam(required = false) String q) {
		return service.list(ArchiveFilter.parse(status), Inputs.clean(q)).stream().map(Depot::toResponse).toList();
	}

	@GetMapping("/{id}")
	@PreAuthorize(SettingsAccess.VIEW)
	DepotDto.Response get(@PathVariable long id) {
		return service.get(id).toResponse();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(SettingsAccess.EDIT)
	DepotDto.Response create(@Valid @RequestBody DepotDto.Request body) {
		return service.create(body).toResponse();
	}

	@PutMapping("/{id}")
	@PreAuthorize(SettingsAccess.EDIT)
	DepotDto.Response update(@PathVariable long id, @Valid @RequestBody DepotDto.Request body) {
		return service.update(id, body).toResponse();
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(SettingsAccess.EDIT)
	DepotDto.Response archive(@PathVariable long id) {
		return service.archive(id).toResponse();
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(SettingsAccess.EDIT)
	DepotDto.Response unarchive(@PathVariable long id) {
		return service.unarchive(id).toResponse();
	}

}
