package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.MoveType;
import dz.erp.backend.stock.StockLedger;
import dz.erp.backend.stock.StockMoveRequest;

import org.springframework.beans.factory.annotation.Autowired;

/**
 * Receptions → stock → CMUP (BLUEPRINT Groups 4 and 5), through the real API. Every expected number is computed by
 * hand in the comments.
 */
class PurchaseCmupIntegrationTests extends DocumentTestBase {

	@Autowired
	private StockLedger ledger;

	@Test
	void twoReceptionsAtDifferentCosts() {
		Shop s = shop("Cmup Two Receipts");
		long p = product(s, "P1", s.tva19());
		JsonNode r1 = receipt(s, line(p, "10", "100"));
		assertThat(r1.at("/number").asString()).matches("BR-\\d{4}-00001");
		assertThat(r1.at("/companyTaxRegime").asString()).isEqualTo("NORMAL");
		assertThat(dec(r1.at("/lines/0/unitCost"))).as("NORMAL: 1000 / 10, TVA not a cost").isEqualByComparingTo("100");
		assertThat(cmup(p)).as("no stock before: CMUP = unit cost").isEqualByComparingTo("100");

		receipt(s, line(p, "30", "120"));
		// (10 x 100 + 30 x 120) / (10 + 30) = 4600 / 40 = 115
		assertThat(cmup(p)).isEqualByComparingTo("115.0000");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("40");
		assertThat(db.sql("SELECT string_agg(move_type || ':' || quantity || '@' || unit_cost, ',' ORDER BY id) FROM stock_move WHERE product_id = ?")
			.param(p).query(String.class).single()).isEqualTo("PURCHASE_IN:10.000@100.0000,PURCHASE_IN:30.000@120.0000");
	}

	@Test
	void anIfuCompanyIncludesTvaInTheCost() {
		Shop s = shop("Cmup IFU");
		db.sql("UPDATE company SET tax_regime = 'IFU' WHERE id = ?").param(s.companyId()).update();
		long p = product(s, "P1", s.tva19());
		long q = product(s, "P2", s.tva9());
		JsonNode r = receipt(s, line(p, "10", "100"), line(q, "3", "33.33"));
		assertThat(r.at("/companyTaxRegime").asString()).isEqualTo("IFU");
		// P1: (1000.00 + TVA 190.00) / 10 = 119
		assertThat(dec(r.at("/lines/0/unitCost"))).isEqualByComparingTo("119.0000");
		// P2: line HT 3 x 33.33 = 99.99, TVA 9 % = 8.9991 → 9.00, (99.99 + 9.00) / 3 = 36.33
		assertThat(dec(r.at("/lines/1/unitCost"))).isEqualByComparingTo("36.3300");
		assertThat(cmup(p)).isEqualByComparingTo("119");
		assertThat(cmup(q)).isEqualByComparingTo("36.33");
		// the supplier's TVA is still on its bill: 1000 + 99.99 = 1099.99 HT, TVA 190.00 + 9.00 → TTC 1298.99
		assertThat(dec(r.at("/totals/totalTtc"))).isEqualByComparingTo("1298.99");
	}

	@Test
	void landedCostsByValueAndByQuantity() {
		Shop s = shop("Cmup Landed");
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva19());

		// ---------- by VALUE: A 10 x 100 = 1000, B 30 x 50 = 1500; transport 200 → A 80, B 120 ----------
		Res draft = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(a, "10", "100"), line(b, "30", "50"))));
		Res withCost = s.owner().post("/api/purchases/documents/" + draft.id() + "/landed-costs",
				body("description", "Transport", "amountHt", 200, "supplierId", supplier(s, "TRANS")));
		assertThat(withCost.status()).isEqualTo(201);
		assertThat(dec(withCost.at("/lines/0/landedCostAmount"))).isEqualByComparingTo("80.00");
		assertThat(dec(withCost.at("/lines/1/landedCostAmount"))).isEqualByComparingTo("120.00");
		assertThat(dec(withCost.at("/totals/landedCostTotal"))).isEqualByComparingTo("200");
		JsonNode v = validate(s.owner(), draft.id()).body();
		assertThat(dec(v.at("/lines/0/unitCost"))).as("(1000 + 80) / 10").isEqualByComparingTo("108.0000");
		assertThat(dec(v.at("/lines/1/unitCost"))).as("(1500 + 120) / 30").isEqualByComparingTo("54.0000");
		// landed costs are not on the supplier's bill: TTC = 2500 + 19 % = 2975.00
		assertThat(dec(v.at("/totals/totalTtc"))).isEqualByComparingTo("2975.00");
		assertThat(cmup(a)).isEqualByComparingTo("108");
		assertThat(cmup(b)).isEqualByComparingTo("54");

		// ---------- by QUANTITY: same lines on new products; 200 over 10 + 30 pieces → C 50, D 150 ----------
		long c = product(s, "C", s.tva19());
		long dd = product(s, "D", s.tva19());
		Res draft2 = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(c, "10", "100"), line(dd, "30", "50"))));
		s.owner().post("/api/purchases/documents/" + draft2.id() + "/landed-costs",
				body("description", "Déchargement", "amountHt", 200, "allocationMethod", "QUANTITY"));
		JsonNode q = validate(s.owner(), draft2.id()).body();
		assertThat(dec(q.at("/lines/0/landedCostAmount"))).isEqualByComparingTo("50.00");
		assertThat(dec(q.at("/lines/0/unitCost"))).as("(1000 + 50) / 10").isEqualByComparingTo("105.0000");
		assertThat(dec(q.at("/lines/1/unitCost"))).as("(1500 + 150) / 30").isEqualByComparingTo("55.0000");

		// not on an order (it never moves stock); not on a validated document
		long order = createDoc(s.owner(), doc("ORDER", s, List.of(line(a, "1", "1")))).id();
		assertThat(s.owner().post("/api/purchases/documents/" + order + "/landed-costs",
				body("description", "x", "amountHt", 10)).code()).isEqualTo("LANDED_COSTS_NOT_ALLOWED");
		assertThat(s.owner().post("/api/purchases/documents/" + draft.id() + "/landed-costs",
				body("description", "x", "amountHt", 10)).code()).isEqualTo("NOT_DRAFT");
	}

	@Test
	void cancellingAReceptionRestoresStockAndCmup() {
		Shop s = shop("Cmup Cancel");
		long p = product(s, "P1", s.tva19());
		receipt(s, line(p, "10", "100"));
		long second = receipt(s, line(p, "10", "200")).at("/id").asLong();
		// (10 x 100 + 10 x 200) / 20 = 150
		assertThat(cmup(p)).isEqualByComparingTo("150");

		assertThat(s.owner().post("/api/purchases/documents/" + second + "/cancel", body("reason", " ")).code())
			.as("reason required").isEqualTo("VALIDATION_ERROR");
		Res cancelled = s.owner().post("/api/purchases/documents/" + second + "/cancel", body("reason", "Erreur de saisie"));
		assertThat(cancelled.status()).isEqualTo(200);
		assertThat(cancelled.at("/status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.at("/cancelReason").asString()).isEqualTo("Erreur de saisie");
		// (20 x 150 - 10 x 200) / (20 - 10) = 1000 / 10 = 100
		assertThat(cmup(p)).isEqualByComparingTo("100");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("10");
		assertThat(db.sql("""
				SELECT COUNT(*) FROM stock_move r JOIN stock_move o ON o.id = r.reversal_of_move_id
				 WHERE r.product_id = ? AND r.move_type = 'PURCHASE_IN' AND r.quantity = -10 AND r.unit_cost = 200
				   AND r.purchase_line_id = o.purchase_line_id""")
			.param(p).query(Long.class).single()).as("exact reversal row (same type, source, cost)").isEqualTo(1);
		assertThat(s.owner().post("/api/purchases/documents/" + second + "/cancel", body("reason", "encore")).code())
			.isEqualTo("NOT_VALIDATED");
	}

	@Test
	void cancelIsRefusedWhenTheGoodsAlreadyLeft() {
		Shop s = shop("Cmup Cancel Refused");
		long p = product(s, "P1", s.tva19());
		long r = receipt(s, line(p, "10", "100")).at("/id").asLong();
		// a count finds only 5: ADJUSTMENT_OUT of 5 (like a sale taking the goods)
		Res count = s.owner().post("/api/stock/counts", body("kind", "COUNT", "depotId", s.depotId(), "lines",
				List.of(body("productId", p, "countedQty", 5))));
		assertThat(s.owner().post("/api/stock/counts/" + count.id() + "/validate").status()).isEqualTo(200);
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("5");

		Res refused = s.owner().post("/api/purchases/documents/" + r + "/cancel", body("reason", "retour"));
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("INSUFFICIENT_STOCK");
		assertThat(refused.at("/details/productId").asLong()).isEqualTo(p);
		assertThat(refused.at("/details/productCode").asString()).isEqualTo("P1");
		assertThat(refused.at("/details/depotId").asLong()).isEqualTo(s.depotId());
		assertThat(refused.at("/details/depotCode").asString()).isEqualTo("PRIN");
		// 5 in stock - 10 = -5
		assertThat(dec(refused.at("/details/resultingQuantity"))).isEqualByComparingTo("-5");
		assertThat(dec(refused.at("/details/availableQuantity"))).isEqualByComparingTo("5");
		// nothing changed
		assertThat(s.owner().get("/api/purchases/documents/" + r).at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("5");
		assertThat(cmup(p)).isEqualByComparingTo("100");
	}

	@Test
	void aReturnLeavesAtTheCurrentCmupWhichDoesNotChange() {
		Shop s = shop("Cmup Return");
		long p = product(s, "P1", s.tva19());
		long r1 = receipt(s, line(p, "10", "100")).at("/id").asLong();
		long r2 = receipt(s, line(p, "10", "200")).at("/id").asLong();
		assertThat(cmup(p)).isEqualByComparingTo("150");
		JsonNode invoice = validated(s.owner(), doc("INVOICE", s, List.of(), "receiptIds", List.of(r1, r2),
				"supplierInvoiceNumber", "FAC-77", "supplierInvoiceDate", "2026-11-01"));
		long invoiceLineAt200 = invoice.at("/lines/1/id").asLong();

		// send back 4 of the pieces bought at 200: they leave at the CMUP (150), the CMUP stays 150
		Res draft = createDoc(s.owner(), doc("CREDIT_NOTE", s,
				List.of(body("sourceLineId", invoiceLineAt200, "quantity", 4)), "sourceDocumentId", invoice.at("/id").asLong(),
				"returnsGoods", true));
		assertThat(draft.status()).as("%s", draft.body()).isEqualTo(201);
		assertThat(dec(draft.at("/lines/0/unitPriceHt"))).as("price of the invoice line").isEqualByComparingTo("200");
		assertThat(validate(s.owner(), draft.id()).code()).as("the supplier's credit note number").isEqualTo("VALIDATION_ERROR");
		s.owner().putCurrent("/api/purchases/documents/" + draft.id(), doc("CREDIT_NOTE", s,
				List.of(body("sourceLineId", invoiceLineAt200, "quantity", 4)), "sourceDocumentId", invoice.at("/id").asLong(),
				"returnsGoods", true, "supplierInvoiceNumber", "AV-9", "supplierInvoiceDate", "2026-11-05"));
		JsonNode note = validate(s.owner(), draft.id()).body();
		assertThat(note.at("/number").asString()).matches("AF-\\d{4}-00001");
		assertThat(dec(note.at("/lines/0/unitCost"))).isEqualByComparingTo("150");
		assertThat(dec(note.at("/totals/totalTtc"))).as("4 x 200 = 800 + 19 %").isEqualByComparingTo("952.00");
		assertThat(cmup(p)).isEqualByComparingTo("150");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("16");
		assertThat(db.sql("SELECT unit_cost FROM stock_move WHERE product_id = ? AND move_type = 'PURCHASE_RETURN_OUT'")
			.param(p).query(BigDecimal.class).single()).isEqualByComparingTo("150");
		assertThat(s.owner().get("/api/purchases/documents/" + invoice.at("/id").asLong()).at("/lines/1/returnedQtyBase")
			.decimalValue()).isEqualByComparingTo("4");

		// 10 invoiced - 4 returned = 6 left: 7 is refused
		Res tooMuch = createDoc(s.owner(), doc("CREDIT_NOTE", s, List.of(body("sourceLineId", invoiceLineAt200, "quantity", 7)),
				"sourceDocumentId", invoice.at("/id").asLong(), "returnsGoods", true));
		assertThat(tooMuch.code()).isEqualTo("RETURN_EXCEEDS_INVOICED");
		assertThat(dec(tooMuch.at("/details/remainingQtyBase"))).isEqualByComparingTo("6");
	}

	/**
	 * Two receptions of the same product at the same moment: the second one WAITS on the product row lock until the
	 * first commits, then reads the stock and CMUP it left. Without the lock both would read "stock 0" and the CMUP
	 * would end as one of the two costs.
	 */
	@Test
	void concurrentReceptionsAreSerializedByTheProductLock() throws Exception {
		Shop s = shop("Cmup Concurrency");
		long p = product(s, "P1", s.tva19());
		// two draft lines to point the moves at
		long lineA = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(p, "10", "100")))).at("/lines/0/id").asLong();
		long lineB = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(p, "30", "120")))).at("/lines/0/id").asLong();
		CurrentUser owner = ownerUser(s);
		CountDownLatch firstRecorded = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> first = pool.submit(() -> inTransaction(owner, () -> {
				ledger.record(List.of(new StockMoveRequest(s.depotId(), p, null, MoveType.PURCHASE_IN, d("10"), d("100"),
						MoveSource.PURCHASE_LINE, lineA)));
				firstRecorded.countDown();
				Thread.sleep(1500);                                  // keep the product lock a while
				return null;
			}));
			assertThat(firstRecorded.await(30, TimeUnit.SECONDS)).isTrue();
			long start = System.nanoTime();
			Future<?> second = pool.submit(() -> inTransaction(owner, () -> ledger.record(List.of(new StockMoveRequest(
					s.depotId(), p, null, MoveType.PURCHASE_IN, d("30"), d("120"), MoveSource.PURCHASE_LINE, lineB)))));
			first.get(30, TimeUnit.SECONDS);
			second.get(30, TimeUnit.SECONDS);
			assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).as("the second waited").isGreaterThan(500);
		}
		finally {
			pool.shutdownNow();
		}
		// (10 x 100 + 30 x 120) / 40 = 115
		assertThat(cmup(p)).isEqualByComparingTo("115");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("40");
	}

	/** Same thing over the API: a reception and a direct invoice (two series) validated at the same moment. */
	@Test
	void parallelValidationsOverTheApiGiveTheRightCmup() throws Exception {
		Shop s = shop("Cmup Parallel Api");
		long p = product(s, "P1", s.tva19());
		Api manager = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER), PASSWORD);
		long receipt = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(p, "10", "100")))).id();
		long invoice = createDoc(manager, doc("INVOICE", s, List.of(line(p, "30", "120")), "supplierInvoiceNumber", "F-1",
				"supplierInvoiceDate", "2026-11-10")).id();
		CyclicBarrier start = new CyclicBarrier(2);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<Res> a = pool.submit(() -> {
				start.await();
				return validate(s.owner(), receipt);
			});
			Future<Res> b = pool.submit(() -> {
				start.await();
				return validate(manager, invoice);
			});
			assertThat(a.get(60, TimeUnit.SECONDS).status()).isEqualTo(200);
			assertThat(b.get(60, TimeUnit.SECONDS).status()).isEqualTo(200);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(cmup(p)).isEqualByComparingTo("115");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("40");
	}

}
