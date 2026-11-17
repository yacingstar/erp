package dz.erp.backend.platform;

import java.util.LinkedHashMap;
import java.util.Map;

import dz.erp.backend.platform.audit.AuditLog;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public API of the platform module for the other modules: writes one audit_log row (who = the logged-in user, when =
 * now, which row, old → new values as JSONB) in the CALLER's transaction, so the row rolls back with the change.
 * BLUEPRINT Group 1 "Audit"; the screen « Journal d'audit » reads them (platform.audit.view).
 * <p>
 * RULES: only important changes (prices, imports, cost-relevant fields, credit terms, company settings, document
 * validations / cancellations, payment cancels / bounces, cash sessions...), and NEVER a secret (password, hash,
 * session id, token).
 * <p>
 * Every row written here belongs to the user's CURRENT company (audit_log.company_id, V23): all these changes are
 * changes of one company. The audit screen shows it only to the users allowed to audit that company.
 */
@Component
public class AuditTrail {

	private final AuditLog log;

	AuditTrail(AuditLog log) {
		this.log = log;
	}

	/**
	 * @param entityType the table, e.g. "product", "sales_document"
	 * @param action     what happened, e.g. "PRICE_CHANGE", "SALES_VALIDATE"
	 * @param oldValues  before (null for a creation / an event without "before")
	 * @param newValues  after (null for a removal)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(String entityType, long entityId, String action, Map<String, ?> oldValues,
			Map<String, ?> newValues) {
		Long companyId = CurrentUserContext.current().map(CurrentUser::companyId).orElse(null);
		log.recordForCompany(companyId, entityType, entityId, action, oldValues, newValues);
	}

	/** An ordered map that accepts null values: {@code values("number", n, "totalTtc", ttc)}. */
	public static Map<String, Object> values(Object... keyValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

}
