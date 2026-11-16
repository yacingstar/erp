package dz.erp.backend.platform.audit;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.Inputs;
import dz.erp.backend.shared.web.PageRequests;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Screen « Paramètres > Journal d'audit » (read-only).
 * <pre>
 * GET /api/settings/audit?userId=&amp;entityType=&amp;entityId=&amp;action=&amp;from=&amp;to=&amp;page=&amp;size=   platform.audit.view
 * GET /api/settings/audit/options       entity types, actions, users present in the journal         platform.audit.view
 * </pre>
 * Period default = the current month (Algiers); newest first; size at most {@value PageRequests#MAX_SIZE}.
 */
@RestController
@RequestMapping("/api/settings/audit")
@Validated
class AuditController {

	static final String VIEW = "hasAuthority('platform.audit.view')";

	private final AuditJournal journal;

	AuditController(AuditJournal journal) {
		this.journal = journal;
	}

	@GetMapping
	@PreAuthorize(VIEW)
	PageResponse<AuditJournal.Entry> list(@RequestParam(required = false) @Positive Long userId,
			@RequestParam(required = false) @Size(max = 60) String entityType,
			@RequestParam(required = false) @Positive Long entityId,
			@RequestParam(required = false) @Size(max = 60) String action,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "0") @Min(0) int page,
			@RequestParam(defaultValue = "50") @Min(1) @Max(PageRequests.MAX_SIZE) int size) {
		return journal.list(new AuditJournal.Filter(userId, Inputs.clean(entityType), entityId, Inputs.clean(action),
				from, to), page, size);
	}

	@GetMapping("/options")
	@PreAuthorize(VIEW)
	AuditJournal.Options options() {
		return journal.options();
	}

}
