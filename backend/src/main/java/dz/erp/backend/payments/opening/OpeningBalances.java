package dz.erp.backend.payments.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.PartnerOpeningBalances;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.payments.payment.PaymentAllocations;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opening balances (soldes initiaux, BLUEPRINT Group 6): one per customer / supplier, CRUD, and the import of report 13
 * ({@link PartnerOpeningBalances}, the interface master data owns: columns "Solde initial" / "Date solde initial").
 * <ul>
 *   <li>create: one per partner (409 OPENING_BALANCE_EXISTS), partner active, amount not 0;</li>
 *   <li>update: the amount may not go below what counting payments already allocated to it (409
 *       OPENING_BALANCE_BELOW_ALLOCATED); the row is locked while checking (an allocation locks it too);</li>
 *   <li>delete: only when no allocation row points to it (409 OPENING_BALANCE_ALLOCATED).</li>
 * </ul>
 */
@Service
@Transactional
public class OpeningBalances implements PartnerOpeningBalances {

	public static final String CUSTOMER = "CUSTOMER";

	public static final String SUPPLIER = "SUPPLIER";

	/** What the payments need of an opening balance (allocation target). */
	public record Info(long id, Long customerId, Long supplierId, LocalDate balanceDate, BigDecimal amount,
			BigDecimal allocated) {

		public BigDecimal remaining() {
			return amount.subtract(allocated);
		}

	}

	private final OpeningBalanceRepository balances;

	private final PaymentAllocations allocations;

	private final CustomerDirectory customers;

	private final SupplierDirectory suppliers;

	OpeningBalances(OpeningBalanceRepository balances, PaymentAllocations allocations, CustomerDirectory customers,
			SupplierDirectory suppliers) {
		this.balances = balances;
		this.allocations = allocations;
		this.customers = customers;
		this.suppliers = suppliers;
	}

	// ---------- used by the payments ----------

	@Transactional(readOnly = true)
	public Optional<Info> ofCustomer(long customerId) {
		return balances.findByCompanyIdAndCustomerId(CompanyScope.current().companyId(), customerId).map(this::info);
	}

	@Transactional(readOnly = true)
	public Optional<Info> ofSupplier(long supplierId) {
		return balances.findByCompanyIdAndSupplierId(CompanyScope.current().companyId(), supplierId).map(this::info);
	}

	/** The opening balance, LOCKED (FOR UPDATE) until the caller commits (allocation check). */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Info> lock(long id) {
		return balances.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId()).map(this::info);
	}

	// ---------- CRUD ----------

	@Transactional(readOnly = true)
	public PageResponse<OpeningBalanceDto.Detail> list(String partnerType, Long partnerId, Pageable pageable) {
		Specification<OpeningBalance> spec = Specs.inCompany(CompanyScope.current().companyId());
		if (CUSTOMER.equals(partnerType)) {
			spec = spec.and((root, q, cb) -> partnerId == null ? cb.isNotNull(root.get("customerId"))
					: cb.equal(root.get("customerId"), partnerId));
		}
		else if (SUPPLIER.equals(partnerType)) {
			spec = spec.and((root, q, cb) -> partnerId == null ? cb.isNotNull(root.get("supplierId"))
					: cb.equal(root.get("supplierId"), partnerId));
		}
		Page<OpeningBalance> page = balances.findAll(spec, pageable);
		List<OpeningBalanceDto.Detail> items = details(page.getContent());
		return new PageResponse<>(items, page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
	}

	@Transactional(readOnly = true)
	public OpeningBalanceDto.Detail get(long id) {
		return details(List.of(find(id))).getFirst();
	}

	public OpeningBalanceDto.Detail create(OpeningBalanceDto.CreateRequest r) {
		if ((r.customerId() == null) == (r.supplierId() == null)) {
			throw Errors.validation("customerId", "un client OU un fournisseur");
		}
		requireNotZero(r.amount());
		CompanyScope scope = CompanyScope.current();
		Optional<OpeningBalance> existing;
		if (r.customerId() != null) {
			customers.requireActiveCustomer(r.customerId(), "customerId");
			existing = balances.findByCompanyIdAndCustomerId(scope.companyId(), r.customerId());
		}
		else {
			suppliers.requireActiveSupplier(r.supplierId(), "supplierId");
			existing = balances.findByCompanyIdAndSupplierId(scope.companyId(), r.supplierId());
		}
		if (existing.isPresent()) {
			throw exists(existing.get().getId());
		}
		OpeningBalance balance = new OpeningBalance(scope, r.customerId(), r.supplierId());
		balance.change(r.balanceDate() == null ? AlgeriaTime.today() : r.balanceDate(), r.amount(), r.notes());
		balances.saveAndFlush(balance);
		return get(balance.getId());
	}

	public OpeningBalanceDto.Detail update(long id, OpeningBalanceDto.UpdateRequest r) {
		requireNotZero(r.amount());
		OpeningBalance balance = balances.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		requireAmountAllowed(balance, r.amount());
		balance.change(r.balanceDate() == null ? balance.getBalanceDate() : r.balanceDate(), r.amount(), r.notes());
		balances.flush();
		return get(id);
	}

	public void delete(long id) {
		OpeningBalance balance = balances.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		if (allocations.openingBalanceReferenced(id)) {
			throw allocated(id);
		}
		balances.delete(balance);
		balances.flush();
	}

	// ---------- import (PartnerOpeningBalances, master data) ----------

	@Override
	@Transactional(readOnly = true)
	public Optional<Current> current(Partner partner, long partnerId) {
		return row(partner, partnerId).map(this::info)
			.map(i -> new Current(i.amount(), i.balanceDate(), i.allocated()));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<String> checkChange(Partner partner, long partnerId, BigDecimal amount) {
		Optional<OpeningBalance> row = row(partner, partnerId);
		if (row.isEmpty()) {
			return Optional.empty();
		}
		try {
			if (amount.signum() == 0) {
				if (allocations.openingBalanceReferenced(row.get().getId())) {
					return Optional.of("OPENING_BALANCE_ALLOCATED");
				}
				return Optional.empty();
			}
			requireAmountAllowed(row.get(), amount);
			return Optional.empty();
		}
		catch (ApiException ex) {
			return Optional.of(ex.code());
		}
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void set(Partner partner, long partnerId, BigDecimal amount, LocalDate balanceDate) {
		CompanyScope scope = CompanyScope.current();
		Optional<OpeningBalance> row = row(partner, partnerId)
			.flatMap(b -> balances.findForUpdateByIdAndCompanyId(b.getId(), scope.companyId()));
		if (amount.signum() == 0) {
			row.ifPresent(b -> {
				if (allocations.openingBalanceReferenced(b.getId())) {
					throw allocated(b.getId());
				}
				balances.delete(b);
			});
			balances.flush();
			return;
		}
		OpeningBalance balance = row.orElseGet(() -> new OpeningBalance(scope,
				partner == Partner.CUSTOMER ? partnerId : null, partner == Partner.SUPPLIER ? partnerId : null));
		if (row.isPresent()) {
			requireAmountAllowed(balance, amount);
		}
		LocalDate date = balanceDate != null ? balanceDate
				: row.isPresent() ? balance.getBalanceDate() : AlgeriaTime.today();
		balance.change(date, amount, balance.getNotes());
		balances.saveAndFlush(balance);
	}

	// ---------- helpers ----------

	private Optional<OpeningBalance> row(Partner partner, long partnerId) {
		long companyId = CompanyScope.current().companyId();
		return partner == Partner.CUSTOMER ? balances.findByCompanyIdAndCustomerId(companyId, partnerId)
				: balances.findByCompanyIdAndSupplierId(companyId, partnerId);
	}

	private OpeningBalance find(long id) {
		return balances.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

	/** Payments already allocated to it must still fit: allocated <= new amount (when something is allocated). */
	private void requireAmountAllowed(OpeningBalance balance, BigDecimal amount) {
		BigDecimal allocated = allocations.paidOpeningBalances(List.of(balance.getId()))
			.getOrDefault(balance.getId(), BigDecimal.ZERO);
		if (allocated.signum() > 0 && amount.compareTo(allocated) < 0) {
			throw new ApiException(HttpStatus.CONFLICT, "OPENING_BALANCE_BELOW_ALLOCATED",
					"Des règlements sont déjà affectés à ce solde initial : il ne peut pas descendre sous "
							+ allocated.toPlainString() + ".",
					Map.of("allocated", allocated, "amount", amount));
		}
	}

	private static void requireNotZero(BigDecimal amount) {
		if (amount.signum() == 0) {
			throw Errors.validation("amount", "ne peut pas être 0");
		}
	}

	static ApiException exists(long id) {
		return new ApiException(HttpStatus.CONFLICT, "OPENING_BALANCE_EXISTS",
				"Ce partenaire a déjà un solde initial : modifiez-le.", Map.of("openingBalanceId", id));
	}

	private static ApiException allocated(long id) {
		return new ApiException(HttpStatus.CONFLICT, "OPENING_BALANCE_ALLOCATED",
				"Des règlements sont affectés à ce solde initial : il ne peut pas être supprimé.",
				Map.of("openingBalanceId", id));
	}

	private Info info(OpeningBalance b) {
		BigDecimal allocated = allocations.paidOpeningBalances(List.of(b.getId())).getOrDefault(b.getId(),
				BigDecimal.ZERO);
		return new Info(b.getId(), b.getCustomerId(), b.getSupplierId(), b.getBalanceDate(), b.getAmount(), allocated);
	}

	private List<OpeningBalanceDto.Detail> details(List<OpeningBalance> list) {
		Map<Long, BigDecimal> paid = allocations.paidOpeningBalances(list.stream().map(OpeningBalance::getId).toList());
		Set<Long> customerIds = list.stream().map(OpeningBalance::getCustomerId).filter(java.util.Objects::nonNull)
			.collect(Collectors.toSet());
		Set<Long> supplierIds = list.stream().map(OpeningBalance::getSupplierId).filter(java.util.Objects::nonNull)
			.collect(Collectors.toSet());
		Map<Long, CustomerDirectory.CustomerInfo> cs = customers.customers(customerIds);
		Map<Long, SupplierDirectory.SupplierInfo> ss = suppliers.suppliers(supplierIds);
		return list.stream().map(b -> {
			BigDecimal allocated = paid.getOrDefault(b.getId(), BigDecimal.ZERO);
			boolean customer = b.getCustomerId() != null;
			String code = customer ? cs.get(b.getCustomerId()).code() : ss.get(b.getSupplierId()).code();
			String name = customer ? cs.get(b.getCustomerId()).name() : ss.get(b.getSupplierId()).name();
			return new OpeningBalanceDto.Detail(b.getId(), customer ? CUSTOMER : SUPPLIER, b.getCustomerId(),
					b.getSupplierId(), code, name, b.getBalanceDate(), b.getAmount(), b.getCurrency(), allocated,
					b.getAmount().subtract(allocated), b.getNotes(), b.getCreatedAt(), b.getUpdatedAt());
		}).toList();
	}

}
