package dz.erp.backend.platform.settings;

import java.io.IOException;
import java.util.Map;

import jakarta.validation.Valid;

import dz.erp.backend.shared.web.Errors;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * <pre>
 * GET    /api/settings/company        the current company's information          platform.settings.view or edit
 * PUT    /api/settings/company        (whole object)                              platform.settings.edit
 * POST   /api/settings/company/logo   multipart "file": PNG / JPEG, max 500 KB    platform.settings.edit
 * GET    /api/settings/company/logo   the image (404 NOT_FOUND: no logo)          platform.settings.view or edit
 * DELETE /api/settings/company/logo   → 204                                       platform.settings.edit
 * </pre>
 */
@RestController
@RequestMapping("/api/settings/company")
class CompanySettingsController {

	private final CompanySettingsService service;

	private final CompanyLogoService logos;

	CompanySettingsController(CompanySettingsService service, CompanyLogoService logos) {
		this.service = service;
		this.logos = logos;
	}

	@GetMapping
	@PreAuthorize(SettingsAccess.VIEW)
	CompanySettingsDto.Response get() {
		return service.get();
	}

	@PutMapping
	@PreAuthorize(SettingsAccess.EDIT)
	CompanySettingsDto.Response update(@Valid @RequestBody CompanySettingsDto.Request body) {
		return service.update(body);
	}

	/** @return {@code {contentType, size}} */
	@PostMapping("/logo")
	@PreAuthorize(SettingsAccess.EDIT)
	Map<String, Object> uploadLogo(@RequestParam("file") MultipartFile file) throws IOException {
		return logos.upload(file.getBytes());
	}

	@GetMapping("/logo")
	@PreAuthorize(SettingsAccess.VIEW)
	ResponseEntity<byte[]> logo() {
		CompanyLogoService.Logo logo = logos.get().orElseThrow(Errors::notFound);
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(logo.contentType()))
			.cacheControl(CacheControl.noStore())
			.body(logo.content());
	}

	@DeleteMapping("/logo")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@PreAuthorize(SettingsAccess.EDIT)
	void deleteLogo() {
		logos.delete();
	}

}
