package dz.erp.backend.platform.settings;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * <pre>
 * GET /api/settings/company   the current company's information   platform.settings.edit
 * PUT /api/settings/company   (whole object)                       platform.settings.edit
 * </pre>
 */
@RestController
@RequestMapping("/api/settings/company")
class CompanySettingsController {

	private final CompanySettingsService service;

	CompanySettingsController(CompanySettingsService service) {
		this.service = service;
	}

	@GetMapping
	@PreAuthorize(SettingsAccess.EDIT)
	CompanySettingsDto.Response get() {
		return service.get();
	}

	@PutMapping
	@PreAuthorize(SettingsAccess.EDIT)
	CompanySettingsDto.Response update(@Valid @RequestBody CompanySettingsDto.Request body) {
		return service.update(body);
	}

}
