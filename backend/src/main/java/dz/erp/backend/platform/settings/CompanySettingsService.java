package dz.erp.backend.platform.settings;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CURRENT company's information. The id is never taken from the request: it is the company the user works in
 * ({@link CompanyScope}), so nobody can read or change another company of the tenant from here.
 */
@Service
@Transactional
class CompanySettingsService {

	private final CompanyRepository companies;

	CompanySettingsService(CompanyRepository companies) {
		this.companies = companies;
	}

	@Transactional(readOnly = true)
	CompanySettingsDto.Response get() {
		return current().toResponse();
	}

	CompanySettingsDto.Response update(CompanySettingsDto.Request request) {
		Company company = current();
		company.apply(request);
		return companies.saveAndFlush(company).toResponse();
	}

	private Company current() {
		return companies.findById(CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
