package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;

/**
 * Who may do what with payments and treasury (report 20): the Caissier receives and runs his cash session but never
 * pays a supplier; the Commercial receives but has no cash session; the Magasinier sees no money. Depot access: a cash
 * box of a depot the user may not use is invisible / not usable. Company isolation: nothing of another company of the
 * same tenant is visible or usable.
 */
class PaymentAccessIntegrationTests extends PaymentsTestBase {

	@Test
	void permissionsByRole() {
		Shop s = shop("Pay Roles");
		Api owner = s.owner();
		long e = productE(s);
		long c1 = customer(s, "C1");
		long i1 = invoice(s, c1, e, "1", -1, 29).at("/id").asLong();
		long bank = bankAccount(s, "BNA");
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		Api commercial = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON), PASSWORD);
		Api keeper = login(createUser(s.tenant(), s.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);

		// ---------- Caissier: cash session + receive, never pay ----------
		Res session = cashier.post("/api/treasury/cash-sessions", body("accountId", cashBox(s), "openingAmount", 500));
		assertThat(session.status()).as("%s", session.body()).isEqualTo(201);
		JsonNode received = validatedPayment(cashier, paymentIn(c1, "CASH", "400", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i1, "400"))));
		assertThat(received.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(cashier.post(PAYMENTS, paymentOut(s.supplierId(), "CASH", "10", "treasuryAccountId", cashBox(s)))
			.status()).as("no payments.pay").isEqualTo(403);
		long ownerOut = owner.post(PAYMENTS, paymentOut(s.supplierId(), "CASH", "10", "treasuryAccountId", cashBox(s)))
			.id();
		assertThat(cashier.post(PAYMENTS + "/" + ownerOut + "/validate").status()).isEqualTo(403);
		assertThat(cashier.delete(PAYMENTS + "/" + ownerOut).status()).isEqualTo(403);
		assertThat(cashier.post("/api/treasury/movements", body("accountId", cashBox(s), "kind", "EXPENSE", "amount", 30,
				"label", "Sachets")).status()).as("an expense of his box").isEqualTo(201);
		assertThat(cashier.post("/api/treasury/movements", body("accountId", bank, "kind", "EXPENSE", "amount", 30,
				"label", "Frais")).status()).as("not on a bank account").isEqualTo(403);
		assertThat(cashier.post("/api/treasury/transfers", body("fromAccountId", cashBox(s), "toAccountId", bank,
				"amount", 10)).status()).isEqualTo(403);
		assertThat(cashier.get("/api/treasury/accounts").status()).as("no treasury.view").isEqualTo(403);
		assertThat(cashier.get("/api/treasury/cash-accounts").at("/0/openSession/id").asLong()).isEqualTo(session.id());
		assertThat(cashier.post(PAYMENTS + "/" + received.at("/id").asLong() + "/cancel", body("reason", "x")).status())
			.as("no payments.cancel").isEqualTo(403);
		assertThat(cashier.post("/api/treasury/accounts", body("code", "X", "name", "X", "kind", "BANK")).status())
			.isEqualTo(403);
		assertThat(cashier.post("/api/payments/opening-balances", body("customerId", c1, "amount", 5)).status())
			.isEqualTo(403);
		assertThat(cashier.get(PAYMENTS).status()).isEqualTo(200);
		assertThat(cashier.get("/api/payments/aging/customers").status()).as("no reports.finance").isEqualTo(403);
		JsonNode closed = cashier.post("/api/treasury/cash-sessions/" + session.id() + "/close",
				body("countedAmount", 870)).body();
		// 500 + 400 - 30 = 870 → no difference
		assertThat(dec(closed.at("/expectedAmount"))).isEqualByComparingTo("870.00");
		assertThat(dec(closed.at("/difference"))).isEqualByComparingTo("0");

		// ---------- Commercial: receives, no cash session, never pays ----------
		assertThat(commercial.post(PAYMENTS, paymentIn(c1, "CHEQUE", "100", "instrumentNumber", "N1", "instrumentBank",
				"BNA")).status()).isEqualTo(201);
		assertThat(commercial.post("/api/treasury/cash-sessions", body("accountId", cashBox(s), "openingAmount", 0))
			.status()).isEqualTo(403);
		assertThat(commercial.post(PAYMENTS, paymentOut(s.supplierId(), "TRANSFER", "1", "treasuryAccountId", bank))
			.status()).isEqualTo(403);

		// ---------- Magasinier: no money at all ----------
		assertThat(keeper.get(PAYMENTS).status()).isEqualTo(403);
		assertThat(keeper.get("/api/payments/statements/customers/" + c1).status()).isEqualTo(403);
		assertThat(keeper.get("/api/treasury/cash-accounts").status()).isEqualTo(403);
		assertThat(keeper.post(PAYMENTS, paymentIn(c1, "CASH", "1")).status()).isEqualTo(403);
	}

	@Test
	void depotAccessAndCompanyIsolation() {
		Shop s = shop("Pay Access");
		Api owner = s.owner();
		long c1 = customer(s, "C1");
		long d2 = owner.post("/api/settings/depots", body("code", "D2", "name", "Dépôt 2")).id();
		Res box2 = owner.post("/api/treasury/accounts", body("code", "CAISSE-D2", "name", "Caisse D2", "kind", "CASH",
				"depotId", d2));
		assertThat(box2.status()).as("%s", box2.body()).isEqualTo(201);
		long session2 = owner.post("/api/treasury/cash-sessions", body("accountId", box2.id(), "openingAmount", 0)).id();
		openCashSession(s, "0");

		// ---------- a cashier limited to PRIN ----------
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER, s.depotId()), PASSWORD);
		JsonNode boxes = cashier.get("/api/treasury/cash-accounts").body();
		assertThat(boxes.size()).as("only the PRIN cash box").isEqualTo(1);
		assertThat(boxes.at("/0/code").asString()).isEqualTo("CAISSE");
		Res open = cashier.post("/api/treasury/cash-sessions", body("accountId", box2.id(), "openingAmount", 0));
		assertThat(open.status()).isEqualTo(403);
		assertThat(open.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");
		assertThat(cashier.get("/api/treasury/cash-sessions/current?accountId=" + box2.id()).status()).isEqualTo(404);
		assertThat(cashier.get("/api/treasury/cash-sessions/" + session2).status()).isEqualTo(404);
		assertThat(cashier.post("/api/treasury/cash-sessions/" + session2 + "/close", body("countedAmount", 0)).status())
			.isEqualTo(404);
		assertThat(cashier.get("/api/treasury/cash-sessions").at("/totalItems").asInt()).as("PRIN sessions only")
			.isEqualTo(1);
		Res pay = cashier.post(PAYMENTS, paymentIn(c1, "CASH", "10", "treasuryAccountId", box2.id()));
		assertThat(pay.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");
		assertThat(pay.at("/details/field").asString()).isEqualTo("treasuryAccountId");
		assertThat(cashier.post("/api/treasury/movements", body("accountId", box2.id(), "kind", "EXPENSE", "amount", 1,
				"label", "x")).code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");

		// ---------- a second company of the same tenant ----------
		long company1 = s.companyId();
		long tenant = s.tenant().tenantId();
		long company2 = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Iso Pay 2 SARL') RETURNING id")
			.param(tenant).query(Long.class).single();
		long depot2 = db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt') RETURNING id")
			.params(tenant, company2).query(Long.class).single();
		db.sql("INSERT INTO price_level (tenant_id, company_id, name, sort_order, is_default) VALUES (?, ?, 'Gros', 1, TRUE)")
			.params(tenant, company2).update();
		long payment1 = validatedPayment(owner, paymentIn(c1, "CASH", "25", "treasuryAccountId", cashBox(s))).at("/id")
			.asLong();
		long opening1 = openingBalance(s, "customerId", c1, "100", day(-1));

		owner.selectCompany(company2);
		long customer2 = owner.post("/api/masterdata/customers", body("code", "K2", "name", "Client 2")).id();
		Res box3 = owner.post("/api/treasury/accounts", body("code", "CAISSE", "name", "Caisse", "kind", "CASH",
				"depotId", depot2));
		assertThat(box3.status()).as("same code in another company: %s", box3.body()).isEqualTo(201);
		for (Res res : List.of(owner.get(PAYMENTS + "/" + payment1), owner.post(PAYMENTS + "/" + payment1 + "/validate"),
				owner.post(PAYMENTS + "/" + payment1 + "/cancel", body("reason", "x")),
				owner.get(PAYMENTS + "/" + payment1 + "/pdf"), owner.get("/api/treasury/accounts/" + cashBox(s)),
				owner.get("/api/treasury/cash-sessions/" + session2),
				owner.get("/api/payments/opening-balances/" + opening1),
				owner.get("/api/payments/statements/customers/" + c1),
				owner.get("/api/payments/open-items?partnerType=CUSTOMER&partnerId=" + c1))) {
			assertThat(res.status()).as("%s", res.body()).isEqualTo(404);
		}
		assertThat(owner.get(PAYMENTS).at("/totalItems").asInt()).isZero();
		assertThat(owner.get("/api/payments/aging/customers").at("/rows").size()).isZero();
		assertThat(owner.get("/api/treasury/accounts").body().size()).as("only its own CAISSE").isEqualTo(1);
		assertThat(owner.post(PAYMENTS, paymentIn(c1, "CASH", "1")).code()).as("company-1 customer")
			.isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post(PAYMENTS, paymentIn(customer2, "CASH", "1", "treasuryAccountId", cashBox(s))).code())
			.as("company-1 cash box").isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/treasury/cash-sessions", body("accountId", cashBox(s), "openingAmount", 0)).code())
			.isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/payments/opening-balances", body("customerId", c1, "amount", 5)).code())
			.isEqualTo("INVALID_REFERENCE");
		owner.selectCompany(company1);
		assertThat(owner.get(PAYMENTS).at("/totalItems").asInt()).isEqualTo(1);
	}

}
