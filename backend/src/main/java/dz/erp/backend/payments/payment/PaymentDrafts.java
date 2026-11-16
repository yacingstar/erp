package dz.erp.backend.payments.payment;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Draft payments: create, change (PUT = the whole draft, allocations included), delete. Each call is one transaction.
 * The partner must be active, the account usable (active, of a depot the user may use) and fit the method
 * ({@link PaymentRules}); allocations are checked against what remains to pay ({@link PaymentAllocator}). A draft
 * counts for nothing: no number, no movement, its allocations don't pay anything yet.
 */
@Service
@Transactional
public class PaymentDrafts {

	private final PaymentRepository payments;

	private final PaymentAllocations allocations;

	private final PaymentAllocator allocator;

	private final PaymentReads reads;

	private final TreasuryAccounts accounts;

	private final CustomerDirectory customers;

	private final SupplierDirectory suppliers;

	PaymentDrafts(PaymentRepository payments, PaymentAllocations allocations, PaymentAllocator allocator,
			PaymentReads reads, TreasuryAccounts accounts, CustomerDirectory customers, SupplierDirectory suppliers) {
		this.payments = payments;
		this.allocations = allocations;
		this.allocator = allocator;
		this.reads = reads;
		this.accounts = accounts;
		this.customers = customers;
		this.suppliers = suppliers;
	}

	public PaymentDto.Detail create(PaymentDto.Request r) {
		Payment p = createDraft(r, true);
		return reads.detail(p);
	}

	/**
	 * The draft, saved, with its allocations.
	 *
	 * @param checkPermission false for the counter sale: sales.counter ("créer, valider et encaisser") already allows
	 *                        the cashier to cash the sale, payments.receive is not required there
	 */
	Payment createDraft(PaymentDto.Request r, boolean checkPermission) {
		if (checkPermission) {
			PaymentAccess.requireDirection(r.direction());
		}
		// exactly one partner. IN from a customer / OUT to a supplier = a payment; OUT to a customer / IN from a
		// supplier = a REFUND (prompt 24), allocated to a credit note or to an advance
		boolean in = Payment.IN.equals(r.direction());
		if ((r.customerId() == null) == (r.supplierId() == null)) {
			throw Errors.validation(in ? "customerId" : "supplierId", "un client OU un fournisseur");
		}
		if (r.customerId() != null) {
			customers.requireActiveCustomer(r.customerId(), "customerId");
		}
		else {
			suppliers.requireActiveSupplier(r.supplierId(), "supplierId");
		}
		Payment p = new Payment(CompanyScope.current(), r.direction(), r.customerId(), r.supplierId());
		apply(p, r);
		payments.saveAndFlush(p);
		allocator.allocate(p, r.allocations(), Boolean.TRUE.equals(r.autoAllocate()), "allocations");
		return p;
	}

	/** PUT = the whole draft; locked, {@code r.version} must be the current one (409 STALE_VERSION). */
	public PaymentDto.Detail update(long id, PaymentDto.Request r) {
		Payment p = payments.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		PaymentAccess.requireDirection(p.getDirection());
		Versions.check(p.getVersion(), r.version());
		if (!p.isDraft()) {
			throw Errors.notDraft(p.getStatus());
		}
		if (!p.getDirection().equals(r.direction())) {
			throw Errors.validation("direction", "ne peut pas changer");
		}
		Long partner = p.isCustomer() ? r.customerId() : r.supplierId();
		if (partner == null || partner != p.partnerId() || (p.isCustomer() ? r.supplierId() : r.customerId()) != null) {
			throw Errors.validation(p.isCustomer() ? "customerId" : "supplierId", "ne peut pas changer");
		}
		// allocations first (the amount may go down: the V10 trigger checks allocations <= amount)
		allocations.deleteAll(p.getId());
		apply(p, r);
		payments.flush();
		allocator.allocate(p, r.allocations(), Boolean.TRUE.equals(r.autoAllocate()), "allocations");
		return reads.detail(p);
	}

	public void delete(long id) {
		Payment p = lockDraft(id);
		allocations.deleteAll(p.getId());
		payments.delete(p);
		payments.flush();
	}

	private void apply(Payment p, PaymentDto.Request r) {
		if (r.treasuryAccountId() != null) {
			TreasuryAccount account = accounts.requireUsable(r.treasuryAccountId(), "treasuryAccountId");
			PaymentRules.checkAccount(p.getDirection(), r.method(), account, "treasuryAccountId");
		}
		p.change(r.paymentDate() == null ? AlgeriaTime.today() : r.paymentDate(), r.method(), r.amount(),
				r.treasuryAccountId(), r.instrumentNumber(), r.instrumentBank(), r.instrumentDueDate(), r.drawerName(),
				r.notes());
	}

	private Payment lockDraft(long id) {
		Payment p = payments.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		PaymentAccess.requireDirection(p.getDirection());
		if (!p.isDraft()) {
			throw Errors.notDraft(p.getStatus());
		}
		return p;
	}

}
