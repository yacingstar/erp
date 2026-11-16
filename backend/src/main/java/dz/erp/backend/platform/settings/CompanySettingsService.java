package dz.erp.backend.platform.settings;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CURRENT company's information. The id is never taken from the request: it is the company the user works in
 * ({@link CompanyScope}), so nobody can read or change another company of the tenant from here.
 * <p>
 * A save is locked and needs the version the form read (optimistic locking, 409 STALE_VERSION); it writes one audit
 * row (COMPANY_SETTINGS) with the fields that changed, old → new.
 */
@Service
@Transactional
class CompanySettingsService {

	/** Not part of the audit: they change by themselves or are not edited here. */
	private static final Set<String> NOT_AUDITED = Set.of("id", "hasLogo", "currency", "updatedAt", "version");

	private final CompanyRepository companies;

	private final AuditTrail audit;

	CompanySettingsService(CompanyRepository companies, AuditTrail audit) {
		this.companies = companies;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	CompanySettingsDto.Response get() {
		return current().toResponse();
	}

	CompanySettingsDto.Response update(CompanySettingsDto.Request request) {
		Company company = companies.findForUpdateById(CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
		Versions.check(company.getVersion(), request.version());
		CompanySettingsDto.Response before = company.toResponse();
		company.apply(request);
		CompanySettingsDto.Response after = companies.saveAndFlush(company).toResponse();
		Map<String, Object> oldValues = new LinkedHashMap<>();
		Map<String, Object> newValues = new LinkedHashMap<>();
		for (RecordComponent c : CompanySettingsDto.Response.class.getRecordComponents()) {
			if (NOT_AUDITED.contains(c.getName())) {
				continue;
			}
			Object o = value(c, before);
			Object n = value(c, after);
			boolean same = o instanceof BigDecimal a && n instanceof BigDecimal b ? a.compareTo(b) == 0 : Objects.equals(o, n);
			if (!same) {
				oldValues.put(c.getName(), o);
				newValues.put(c.getName(), n);
			}
		}
		if (!newValues.isEmpty()) {
			audit.record("company", company.getId(), "COMPANY_SETTINGS", oldValues, newValues);
		}
		return after;
	}

	private static Object value(RecordComponent component, CompanySettingsDto.Response response) {
		try {
			return component.getAccessor().invoke(response);
		}
		catch (ReflectiveOperationException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private Company current() {
		return companies.findById(CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
