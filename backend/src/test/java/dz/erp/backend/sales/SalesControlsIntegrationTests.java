package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;

/** Price / discount control, below-cost check and credit limit. */
class SalesControlsIntegrationTests extends SalesTestBase {

	@Test
	void priceAndDiscountControl() {
		Shop s = shop("Sales Price");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long noPrice = product(s, "NP", s.tva19());
		price(s, a, "150");
		long c1 = customer(s, "C1");
		companySettings(s, "maxDiscountPct", 5);
		assertThat(dec(owner.get("/api/settings/company").at("/maxDiscountPct"))).isEqualByComparingTo("5");
		Api commercial = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON), PASSWORD);

		// without sales.price_override: the level price, discounts up to 5 %
		Res changed = createSale(commercial, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1", "140"))));
		assertThat(changed.status()).isEqualTo(403);
		assertThat(changed.code()).isEqualTo("PRICE_CHANGE_NOT_ALLOWED");
		assertThat(dec(changed.at("/details/levelPrice"))).isEqualByComparingTo("150");
		assertThat(changed.at("/details/field").asString()).isEqualTo("lines[0].unitPriceHt");
		Map<String, Object> sixPct = sale(a, "1");
		sixPct.put("discountPct", 6);
		Res tooMuch = createSale(commercial, salesDoc("DELIVERY", s, c1, List.of(sixPct)));
		assertThat(tooMuch.code()).isEqualTo("DISCOUNT_EXCEEDS_MAX");
		assertThat(dec(tooMuch.at("/details/maxDiscountPct"))).isEqualByComparingTo("5");
		assertThat(tooMuch.at("/details/field").asString()).isEqualTo("lines[0].discountPct");
		Res global = createSale(commercial, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1")), "globalDiscountPct", 6));
		assertThat(global.code()).isEqualTo("DISCOUNT_EXCEEDS_MAX");
		assertThat(global.at("/details/field").asString()).isEqualTo("globalDiscountPct");
		assertThat(createSale(commercial, salesDoc("DELIVERY", s, c1, List.of(sale(noPrice, "1", "10")))).code())
			.isEqualTo("PRICE_NOT_DEFINED");
		Map<String, Object> fivePct = sale(a, "2", "150");
		fivePct.put("discountPct", 5);
		Res ok = createSale(commercial, salesDoc("PROFORMA", s, c1, List.of(fivePct), "globalDiscountPct", 5));
		assertThat(ok.status()).as("%s", ok.body()).isEqualTo(201);
		// 2 x 150 x 0.95 = 285.00; global 5 % = 14.25 → 270.75
		assertThat(dec(ok.at("/totals/totalHt"))).isEqualByComparingTo("270.75");
		// a Commercial prepares but does not validate
		assertThat(validateSale(commercial, ok.id()).status()).isEqualTo(403);

		// with sales.price_override (owner): free
		Map<String, Object> special = sale(a, "1", "140");
		special.put("discountPct", 20);
		Res free = createSale(owner, salesDoc("PROFORMA", s, c1, List.of(special), "globalDiscountPct", 10));
		assertThat(free.status()).as("%s", free.body()).isEqualTo(201);
		// a product without price: the owner must type one
		assertThat(createSale(owner, salesDoc("PROFORMA", s, c1, List.of(sale(noPrice, "1")))).code())
			.isEqualTo("PRICE_NOT_DEFINED");
		assertThat(createSale(owner, salesDoc("PROFORMA", s, c1, List.of(sale(noPrice, "1", "10")))).status())
			.isEqualTo(201);
		// the owner's special-price draft, edited by the Commercial (whole draft again): refused, the level price is back
		Res edited = commercial.putCurrent(SALES + "/" + free.id(), salesDoc("PROFORMA", s, c1, List.of(special)));
		assertThat(edited.code()).isIn("PRICE_CHANGE_NOT_ALLOWED", "DISCOUNT_EXCEEDS_MAX");

		// checked again at validation by the validating user: the level price changed after the draft was saved
		String validator = customRoleUser(s, "Valideur", Set.of("sales.view", "sales.create", "sales.validate"));
		Api val = login(validator, s.tenant().password());
		Res draft = createSale(val, salesDoc("PROFORMA", s, c1, List.of(sale(a, "1"))));
		price(s, a, "155");
		Res stale = validateSale(val, draft.id());
		assertThat(stale.code()).isEqualTo("PRICE_CHANGE_NOT_ALLOWED");
		assertThat(dec(stale.at("/details/levelPrice"))).isEqualByComparingTo("155");
		assertThat(validateSale(owner, draft.id()).status()).as("the owner may keep the old price").isEqualTo(200);
	}

	@Test
	void belowCostNeedsConfirmationOrIsRefusedWithoutShowingTheCost() {
		Shop s = shop("Sales Below Cost");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long never = product(s, "Z", s.tva19());
		price(s, a, "95");
		price(s, never, "1");
		stockIn(s, a, "20", "100");                         // CMUP 100
		long c1 = customer(s, "C1");

		// owner (sees costs): 2 x 90 → 90.0000 per piece < 100
		Res draft = createSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "2", "90"))));
		Res ask = validateSale(owner, draft.id());
		assertThat(ask.status()).isEqualTo(409);
		assertThat(ask.code()).isEqualTo("BELOW_COST_CONFIRMATION_REQUIRED");
		assertThat(dec(ask.at("/details/lines/0/netUnitPriceHt"))).isEqualByComparingTo("90");
		assertThat(dec(ask.at("/details/lines/0/unitCost"))).isEqualByComparingTo("100");
		assertThat(dec(ask.at("/details/lines/0/marginPerUnit"))).isEqualByComparingTo("-10");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("20");
		JsonNode accepted = validateSale(owner, draft.id(), true).body();
		assertThat(accepted.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("18");

		// the global discount counts: 105 with 10 % → 94.50 per piece < 100; 112 with 10 % = 100.80: fine
		Res discounted = createSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1", "105")),
				"globalDiscountPct", 10));
		assertThat(validateSale(owner, discounted.id()).code()).isEqualTo("BELOW_COST_CONFIRMATION_REQUIRED");
		assertThat(dec(validateSale(owner, discounted.id()).at("/details/lines/0/netUnitPriceHt")))
			.isEqualByComparingTo("94.5");
		JsonNode fine = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1", "112")),
				"globalDiscountPct", 10));
		assertThat(fine.at("/status").asString()).isEqualTo("VALIDATED");

		// margin of the accepted delivery: 180.00 - 2 x 100 = -20.00
		JsonNode margin = owner.get(SALES + "/" + draft.id() + "/margin").body();
		assertThat(dec(margin.at("/netHt"))).isEqualByComparingTo("180.00");
		assertThat(dec(margin.at("/cost"))).isEqualByComparingTo("200.00");
		assertThat(dec(margin.at("/margin"))).isEqualByComparingTo("-20.00");
		assertThat(margin.at("/estimated").asBoolean()).isFalse();

		// cashier (no cost view): level price 95 < CMUP 100 → refused, products only, even with acceptBelowCost
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		Res refused = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "acceptBelowCost", true,
				"lines", List.of(sale(a, "1"))));
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("BELOW_COST_NOT_ALLOWED");
		assertThat(refused.at("/details/products/0/productCode").asString()).isEqualTo("A");
		String text = refused.body().toString();
		assertThat(text).doesNotContain("unitCost").doesNotContain("100.0").doesNotContain("margin");
		assertThat(cashier.get(SALES + "/" + draft.id() + "/margin").status()).as("margin needs cost view")
			.isEqualTo(403);
		assertThat(cashier.get(SALES + "/" + draft.id()).at("/lines/0/unitCost").isMissingNode()).isTrue();

		// a product never received (CMUP 0) is not checked (negative stock allowed for this check)
		companySettings(s, "allowNegativeStock", true);
		JsonNode zero = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(never, "1"))));
		assertThat(zero.at("/status").asString()).isEqualTo("VALIDATED");
	}

	@Test
	void creditLimitCountsOpenDeliveriesAndPayments() {
		Shop s = shop("Sales Credit");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "100", "100");
		long c2 = customer(s, "C2", "creditLimit", 2000);
		long tenant = s.tenant().tenantId();
		long cash = idOf("treasury_account", s.companyId(), "code", "CAISSE");
		// opening balance 300; a validated cash payment of 100 counts; a bounced cheque of 500 does not
		db.sql("INSERT INTO opening_balance (tenant_id, company_id, customer_id, balance_date, amount) VALUES (?, ?, ?, CURRENT_DATE, 300)")
			.params(tenant, s.companyId(), c2).update();
		db.sql("""
				INSERT INTO payment (tenant_id, company_id, direction, customer_id, number, status, method, amount,
				                     treasury_account_id, validated_at, partner_name)
				VALUES (?, ?, 'IN', ?, 'RC-T-1', 'VALIDATED', 'CASH', 100, ?, now(), 'C2')""")
			.params(tenant, s.companyId(), c2, cash).update();
		db.sql("""
				INSERT INTO payment (tenant_id, company_id, direction, customer_id, number, status, method, amount,
				                     instrument_number, instrument_status, bounced_at, bounce_reason, validated_at,
				                     partner_name)
				VALUES (?, ?, 'IN', ?, 'RC-T-2', 'VALIDATED', 'CHEQUE', 500, 'CHQ1', 'BOUNCED', now(), 'sans provision', now(),
				        'C2')""")
			.params(tenant, s.companyId(), c2).update();
		String seller = customRoleUser(s, "Vendeur", Set.of("sales.view", "sales.create", "sales.validate",
				"masterdata.cost.view"));
		Api vendeur = login(seller, s.tenant().password());

		// balance 300 - 100 = 200; BL1 892.50 (5 x 150 + 19 %) → exposure 1092.50 <= 2000
		JsonNode bl1 = validatedSale(vendeur, salesDoc("DELIVERY", s, c2, List.of(sale(a, "5"))));
		assertThat(dec(bl1.at("/totals/totalTtc"))).isEqualByComparingTo("892.50");
		// BL2 1071.00 (6 x 150 + 19 %) → 200 + 892.50 (open delivery) + 1071.00 = 2163.50 > 2000
		Res bl2 = createSale(vendeur, salesDoc("DELIVERY", s, c2, List.of(sale(a, "6"))));
		Res refused = validateSale(vendeur, bl2.id());
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("CREDIT_LIMIT_EXCEEDED");
		assertThat(dec(refused.at("/details/balance"))).isEqualByComparingTo("200.00");
		assertThat(dec(refused.at("/details/openDeliveries"))).isEqualByComparingTo("892.50");
		assertThat(dec(refused.at("/details/document"))).isEqualByComparingTo("1071.00");
		assertThat(dec(refused.at("/details/exposure"))).isEqualByComparingTo("2163.50");
		assertThat(dec(refused.at("/details/creditLimit"))).isEqualByComparingTo("2000");
		assertThat(stock(s.depotId(), a)).as("nothing written").isEqualByComparingTo("95");
		// a proforma is never limited
		assertThat(validatedSale(vendeur, salesDoc("PROFORMA", s, c2, List.of(sale(a, "100")))).at("/status").asString())
			.isEqualTo("VALIDATED");
		// sales.credit_override (owner): allowed after an explicit confirmation (prompt 19)
		Res confirm = validateSale(owner, bl2.id());
		assertThat(confirm.code()).isEqualTo("CREDIT_LIMIT_CONFIRMATION_REQUIRED");
		assertThat(dec(confirm.at("/details/exposure"))).isEqualByComparingTo("2163.50");
		assertThat(owner.post(SALES + "/" + bl2.id() + "/validate", body("acceptCreditLimitOverride", true)).status())
			.isEqualTo(200);

		// an invoice FROM deliveries is not credit-checked (the goods are already out): the Vendeur validates the
		// invoice of BL1 although the customer is over the limit (200 + 1071 + 892.50 = 2163.50 > 2000)
		Res inv = createSale(owner, salesDoc("INVOICE", s, c2, List.of(), "deliveryIds", List.of(bl1.at("/id").asLong()),
				"paymentMethod", "TERM"));
		Res invValidated = validateSale(vendeur, inv.id());
		assertThat(invValidated.status()).as("%s", invValidated.body()).isEqualTo(200);
		// a DIRECT invoice is checked: balance 300 + 892.50 (invoice of BL1) - 100 = 1092.50; open BL2 1071.00;
		// 1 x 150 + 19 % = 178.50 → 2342.00 > 2000
		Res direct = createSale(vendeur, salesDoc("INVOICE", s, c2, List.of(sale(a, "1")), "paymentMethod", "TERM"));
		Res directRefused = validateSale(vendeur, direct.id());
		assertThat(directRefused.code()).isEqualTo("CREDIT_LIMIT_EXCEEDED");
		assertThat(dec(directRefused.at("/details/balance"))).isEqualByComparingTo("1092.50");
		assertThat(dec(directRefused.at("/details/openDeliveries"))).isEqualByComparingTo("1071.00");
		assertThat(dec(directRefused.at("/details/exposure"))).isEqualByComparingTo("2342.00");

		// COMPTOIR is never limited, even with a limit set
		long comptoir = comptoir(s);
		JsonNode comptoirData = owner.get("/api/masterdata/customers/" + comptoir).body();
		Map<String, Object> update = body("code", "COMPTOIR", "name", comptoirData.at("/name").asString(),
				"priceLevelId", gros(s), "creditLimit", 10);
		assertThat(owner.putCurrent("/api/masterdata/customers/" + comptoir, update).status()).isEqualTo(200);
		Res counter = vendeur.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))));
		assertThat(counter.status()).as("the Vendeur has no sales.counter").isEqualTo(403);
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		openCashSession(s, "0");
		Res sold = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))));
		assertThat(sold.status()).as("%s", sold.body()).isEqualTo(201);
		// a delivery for COMPTOIR by the Vendeur: not limited either
		assertThat(validatedSale(vendeur, salesDoc("DELIVERY", s, comptoir, List.of(sale(a, "1")))).at("/status")
			.asString()).isEqualTo("VALIDATED");
	}

}
