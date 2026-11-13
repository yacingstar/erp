package dz.erp.backend.masterdata.importer;

import java.io.IOException;
import java.io.UncheckedIOException;

import dz.erp.backend.masterdata.common.MasterDataAccess;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * <pre>
 * GET  /api/masterdata/import/templates/{products|customers|suppliers}.xlsx                     masterdata.edit
 * POST /api/masterdata/import/{type}?mode=preview|commit&onExisting=error|update  (multipart "file")
 *                                                                                               masterdata.edit
 * </pre>
 * Prices in a product file also need masterdata.prices.edit (checked per cell: PERMISSION_REQUIRED).
 */
@RestController
@RequestMapping("/api/masterdata/import")
class ImportController {

	static final MediaType XLSX = MediaType
		.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

	private final ImportService service;

	private final ImportTemplates templates;

	ImportController(ImportService service, ImportTemplates templates) {
		this.service = service;
		this.templates = templates;
	}

	@GetMapping("/templates/{type}.xlsx")
	@PreAuthorize(MasterDataAccess.EDIT)
	ResponseEntity<byte[]> template(@PathVariable String type) {
		ImportType importType = ImportType.fromPath(type);
		return ResponseEntity.ok()
			.contentType(XLSX)
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(importType.templateFileName).build().toString())
			.body(templates.template(importType));
	}

	@PostMapping("/{type}")
	@PreAuthorize(MasterDataAccess.EDIT)
	ImportReport importFile(@PathVariable String type, @RequestParam(defaultValue = "preview") String mode,
			@RequestParam(defaultValue = "error") String onExisting, @RequestPart("file") MultipartFile file) {
		ImportType importType = ImportType.fromPath(type);
		try {
			return service.run(importType, ImportService.mode(mode), ImportService.onExisting(onExisting),
					file.getOriginalFilename(), file.getBytes());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
