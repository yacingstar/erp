package dz.erp.backend.sales.document;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Component;

/**
 * "A proforma is converted only once" (BLUEPRINT Group 3, sales rules): a validated proforma gives at most ONE
 * delivery or direct invoice, unless every document made from it is cancelled (a cancelled delivery frees it again;
 * a draft blocks it until it is deleted). Otherwise 409 PROFORMA_ALREADY_CONVERTED, details
 * {@code {proformaId, documents: [{id, docType, status, number}]}}.
 * <p>
 * Checked when the conversion / the draft is saved (drafts and validated documents count), and again at validation
 * under the lock of the proforma (only validated documents count there: two drafts saved at the same moment can't
 * both be validated).
 */
@Component
class SalesConversions {

	private final SalesDocumentRepository documents;

	SalesConversions(SalesDocumentRepository documents) {
		this.documents = documents;
	}

	/**
	 * @param ownId         the document being saved / validated (not counted), null for a new one
	 * @param validatedOnly true at validation: only validated documents count
	 */
	void requireNotConverted(SalesDocument proforma, Long ownId, boolean validatedOnly) {
		List<SalesDocument> made = documents
			.findByCompanyIdAndSourceDocumentIdOrderByIdAsc(proforma.getCompanyId(), proforma.getId())
			.stream()
			.filter(d -> !Objects.equals(d.getId(), ownId))
			.filter(d -> validatedOnly ? d.isValidated() : !SalesDocument.CANCELLED.equals(d.getStatus()))
			.toList();
		if (made.isEmpty()) {
			return;
		}
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("proformaId", proforma.getId());
		details.put("documents", made.stream().map(SalesReadService::ref).toList());
		throw Errors.conflict("PROFORMA_ALREADY_CONVERTED",
				"Cette proforma a déjà été transformée (annulez ou supprimez d'abord le document obtenu).", details);
	}

}
