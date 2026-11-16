package dz.erp.backend.sales.stampduty;

import java.util.List;

import jakarta.validation.Valid;

import dz.erp.backend.shared.persistence.ArchiveFilter;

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
 * Settings screen, but the table belongs to the sales module, so the endpoint lives here (Spring Modulith: a module
 * only touches its own tables).
 * <pre>
 * GET  /api/settings/stamp-duty-brackets?status=     newest valid_from first      platform.settings.view or edit
 * GET  /api/settings/stamp-duty-brackets/{id}                                     platform.settings.view or edit
 * POST /api/settings/stamp-duty-brackets  {validFrom,amountFrom,amountTo,ratePct,minAmount} → 201
 * PUT  /api/settings/stamp-duty-brackets/{id}
 * POST /api/settings/stamp-duty-brackets/{id}/archive | /unarchive
 * </pre>
 */
@RestController
@RequestMapping("/api/settings/stamp-duty-brackets")
class StampDutyBracketController {

	/** Same expression as the platform settings endpoints (code platform.settings.edit). */
	static final String SETTINGS_EDIT = "hasAuthority('platform.settings.edit')";

	/** Reading: platform.settings.view (read-only screen) or platform.settings.edit. */
	static final String SETTINGS_VIEW = "hasAuthority('platform.settings.view') or hasAuthority('platform.settings.edit')";

	private final StampDutyBracketService service;

	StampDutyBracketController(StampDutyBracketService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(SETTINGS_VIEW)
	List<StampDutyBracketDto.Response> list(@RequestParam(required = false) String status) {
		return service.list(ArchiveFilter.parse(status)).stream().map(StampDutyBracket::toResponse).toList();
	}

	@GetMapping("/{id}")
	@PreAuthorize(SETTINGS_VIEW)
	StampDutyBracketDto.Response get(@PathVariable long id) {
		return service.get(id).toResponse();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@PreAuthorize(SETTINGS_EDIT)
	StampDutyBracketDto.Response create(@Valid @RequestBody StampDutyBracketDto.Request body) {
		return service.create(body).toResponse();
	}

	@PutMapping("/{id}")
	@PreAuthorize(SETTINGS_EDIT)
	StampDutyBracketDto.Response update(@PathVariable long id, @Valid @RequestBody StampDutyBracketDto.Request body) {
		return service.update(id, body).toResponse();
	}

	@PostMapping("/{id}/archive")
	@PreAuthorize(SETTINGS_EDIT)
	StampDutyBracketDto.Response archive(@PathVariable long id) {
		return service.archive(id).toResponse();
	}

	@PostMapping("/{id}/unarchive")
	@PreAuthorize(SETTINGS_EDIT)
	StampDutyBracketDto.Response unarchive(@PathVariable long id) {
		return service.unarchive(id).toResponse();
	}

}
