package dz.erp.backend.masterdata.partner;

import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customers. Price level required (the company's default when none is given), credit limit null = no limit.
 * The COMPTOIR customer (counter sales) can't be archived, and its code can't be changed (that would remove the
 * protection).
 */
@Service
@Transactional
public class CustomerService {

	/** Filters of the customer list (all optional). */
	public record Filter(String q, ArchiveFilter status, String wilaya, Long priceLevelId) {
	}

	private final CustomerRepository customers;

	private final PriceLevelService priceLevels;

	private final AuditTrail audit;

	CustomerService(CustomerRepository customers, PriceLevelService priceLevels, AuditTrail audit) {
		this.audit = audit;
		this.customers = customers;
		this.priceLevels = priceLevels;
	}

	@Transactional(readOnly = true)
	public PageResponse<PartnerDto.ListItem> list(Filter filter, Pageable pageable) {
		long companyId = CompanyScope.current().companyId();
		var spec = PartnerSearch.<Customer>spec(companyId, filter.q(), filter.status(), filter.wilaya());
		if (filter.priceLevelId() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("priceLevelId"), filter.priceLevelId()));
		}
		return PageResponse.of(customers.findAll(spec, pageable), c -> new PartnerDto.ListItem(c.getId(), c.getCode(),
				c.getName(), c.getPhone(), c.getWilaya(), c.getPriceLevelId(), c.terms().creditLimit(), c.isActive()));
	}

	@Transactional(readOnly = true)
	public Customer get(long id) {
		return find(id);
	}

	public Customer create(PartnerFields fields, CustomerTerms terms) {
		CompanyScope scope = CompanyScope.current();
		if (customers.existsByCompanyIdAndCode(scope.companyId(), fields.code())) {
			throw Errors.duplicateCode(fields.code());
		}
		return customers.save(new Customer(scope, fields, withLevel(terms, null)));
	}

	/**
	 * PUT of the form: the row is locked and {@code version} must be the current one (409 STALE_VERSION). A change of
	 * the credit limit or the price level writes an audit row (CUSTOMER_CREDIT_TERMS: old → new).
	 */
	public Customer update(long id, PartnerFields fields, CustomerTerms terms, Long version) {
		Customer customer = customers.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		Versions.check(customer.getVersion(), version);
		CustomerTerms before = customer.terms();
		if (customers.existsByCompanyIdAndCodeAndIdNot(customer.getCompanyId(), fields.code(), id)) {
			throw Errors.duplicateCode(fields.code());
		}
		if (customer.isCounterCustomer() && !Customer.COUNTER_CODE.equals(fields.code())) {
			throw Errors.badRequest("COUNTER_CUSTOMER_CODE_LOCKED",
					"Le code du client comptoir ne peut pas être changé.", java.util.Map.of("code", Customer.COUNTER_CODE));
		}
		customer.apply(fields, withLevel(terms, customer.getPriceLevelId()));
		customers.flush();
		CustomerTerms after = customer.terms();
		boolean limitChanged = before.creditLimit() == null ? after.creditLimit() != null
				: after.creditLimit() == null || before.creditLimit().compareTo(after.creditLimit()) != 0;
		boolean levelChanged = !java.util.Objects.equals(before.priceLevelId(), after.priceLevelId());
		if (limitChanged || levelChanged) {
			audit.record("customer", customer.getId(), "CUSTOMER_CREDIT_TERMS",
					AuditTrail.values("code", customer.getCode(), "creditLimit", before.creditLimit(), "priceLevelId",
							before.priceLevelId(), "priceLevel", priceLevelName(before.priceLevelId())),
					AuditTrail.values("code", customer.getCode(), "creditLimit", after.creditLimit(), "priceLevelId",
							after.priceLevelId(), "priceLevel", priceLevelName(after.priceLevelId())));
		}
		return customer;
	}

	public Customer archive(long id) {
		Customer customer = find(id);
		if (customer.isCounterCustomer()) {
			throw Errors.conflict("COUNTER_CUSTOMER_PROTECTED", "Le client comptoir ne peut pas être archivé.");
		}
		customer.archive();
		return customer;
	}

	public Customer unarchive(long id) {
		Customer customer = find(id);
		customer.unarchive();
		return customer;
	}

	/** No level given → the default level; a given level must be usable (this company, active unless unchanged). */
	private CustomerTerms withLevel(CustomerTerms terms, Long currentLevelId) {
		if (terms.priceLevelId() == null) {
			return terms.withPriceLevel(priceLevels.defaultLevel().getId());
		}
		priceLevels.requireUsable(terms.priceLevelId(), currentLevelId, "priceLevelId");
		return terms;
	}

	private String priceLevelName(Long id) {
		return id == null ? null : priceLevels.get(id).getName();
	}

	private Customer find(long id) {
		return customers.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
