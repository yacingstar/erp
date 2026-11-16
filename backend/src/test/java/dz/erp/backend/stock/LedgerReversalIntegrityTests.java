package dz.erp.backend.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.List;

import org.junit.jupiter.api.Test;

import dz.erp.backend.DocumentTestBase;

import org.springframework.beans.factory.annotation.Value;

/**
 * V20 database rules, tested directly in PostgreSQL as erp_app (RLS on), like the psql tests of report 09: ONE
 * transaction, every expected failure inside a SAVEPOINT (then ROLLBACK TO it), ROLLBACK of everything at the end, so
 * the database is left exactly as it was.
 * <ul>
 *   <li>stock_move: a reversal keeps the original's move_type and source document line (INVALID_REVERSAL);</li>
 *   <li>treasury_movement: a reversal keeps the kind and the payment, and is not a transfer leg; a transfer's second
 *       leg is TRANSFER_OUT / TRANSFER_IN, with the opposite amount, on another account, pointing to a first leg that
 *       is not a reversal nor already linked (INVALID_TRANSFER);</li>
 *   <li>the correct rows (exact reversal, correct second leg) are accepted.</li>
 * </ul>
 */
class LedgerReversalIntegrityTests extends DocumentTestBase {

	@Value("${spring.datasource.password}")
	private String appPassword;

	@Test
	void reversalsAndTransferLegsAreCheckedByTheDatabase() throws SQLException {
		Shop s = shop("Ledger V20");
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva19());
		receipt(s, line(a, "10", "100"), line(b, "5", "50"));
		long cash = cashBox(s);
		long bank = bankAccount(s, "BNA");
		openCashSession(s, "1000");                      // OTHER_IN +1000 « Écart de caisse (ouverture) »
		assertThat(s.owner().post("/api/treasury/transfers", body("fromAccountId", cash, "toAccountId", bank, "amount",
				300, "label", "Versement")).status()).isEqualTo(201);
		long customer = s.owner().post("/api/masterdata/customers", body("code", "C1", "name", "Client")).id();
		Res payment = s.owner().post("/api/payments/payments", body("direction", "IN", "customerId", customer, "method",
				"CASH", "amount", 50, "treasuryAccountId", cash));
		assertThat(s.owner().post("/api/payments/payments/" + payment.id() + "/validate").status()).isEqualTo(200);

		long company = s.companyId();
		long movesBefore = db.sql("SELECT COUNT(*) FROM stock_move WHERE company_id = ?").param(company)
			.query(Long.class).single();
		long movementsBefore = db.sql("SELECT COUNT(*) FROM treasury_movement WHERE company_id = ?").param(company)
			.query(Long.class).single();

		try (Connection c = DriverManager.getConnection(postgres.getJdbcUrl(), "erp_app", appPassword)) {
			c.setAutoCommit(false);
			try (PreparedStatement set = c.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
				set.setString(1, String.valueOf(s.tenant().tenantId()));
				set.execute();
			}
			// ---------- stock_move ----------
			long moveA = single(c, "SELECT id FROM stock_move WHERE company_id = " + company + " AND product_id = " + a);
			long lineA = single(c, "SELECT purchase_line_id FROM stock_move WHERE id = " + moveA);
			long lineB = single(c, "SELECT purchase_line_id FROM stock_move WHERE company_id = " + company
					+ " AND product_id = " + b);
			String reverseA = """
					INSERT INTO stock_move (tenant_id, company_id, depot_id, product_id, move_type, quantity, unit_cost,
					                        purchase_line_id, reversal_of_move_id)
					VALUES (%d, %d, %d, %d, '%%s', -10, 100, %%d, %d)""".formatted(s.tenant().tenantId(), company,
					s.depotId(), a, moveA);
			fails(c, reverseA.formatted("ADJUSTMENT_OUT", lineA), "INVALID_REVERSAL", "move_type");
			fails(c, reverseA.formatted("PURCHASE_IN", lineB), "INVALID_REVERSAL", "source document line");
			fails(c, """
					INSERT INTO stock_move (tenant_id, company_id, depot_id, product_id, move_type, quantity, unit_cost,
					                        inventory_line_id, reversal_of_move_id)
					SELECT tenant_id, company_id, depot_id, product_id, move_type, -quantity, unit_cost,
					       NULL, id FROM stock_move WHERE id = %d""".formatted(moveA), "INVALID_REVERSAL",
					"source document line");                       // the trigger refuses before the CHECK
			ok(c, reverseA.formatted("PURCHASE_IN", lineA));           // the exact reversal is accepted

			// ---------- treasury_movement: reversals ----------
			long opening = single(c, "SELECT id FROM treasury_movement WHERE company_id = " + company
					+ " AND kind = 'OTHER_IN' AND treasury_account_id = " + cash);
			long out = single(c, "SELECT id FROM treasury_movement WHERE company_id = " + company
					+ " AND kind = 'TRANSFER_OUT'");
			long in = single(c, "SELECT id FROM treasury_movement WHERE company_id = " + company
					+ " AND kind = 'TRANSFER_IN'");
			String reverseOpening = """
					INSERT INTO treasury_movement (tenant_id, company_id, treasury_account_id, kind, amount, payment_id,
					                               transfer_counterpart_id, reversal_of_movement_id)
					VALUES (%d, %d, %d, '%%s', -1000, %%s, %%s, %d)""".formatted(s.tenant().tenantId(), company, cash,
					opening);
			fails(c, reverseOpening.formatted("OTHER_OUT", "NULL", "NULL"), "INVALID_REVERSAL", "kind");
			fails(c, reverseOpening.formatted("OTHER_IN", payment.id(), "NULL"), "INVALID_REVERSAL", "payment");
			fails(c, reverseOpening.formatted("OTHER_IN", "NULL", out), "INVALID_TRANSFER", "reversal row");
			ok(c, reverseOpening.formatted("OTHER_IN", "NULL", "NULL"));

			// ---------- treasury_movement: transfer legs ----------
			String leg = """
					INSERT INTO treasury_movement (tenant_id, company_id, treasury_account_id, kind, amount,
					                               transfer_counterpart_id)
					VALUES (%d, %d, %%d, '%%s', %%s, %%d) RETURNING id""".formatted(s.tenant().tenantId(), company);
			long first = single(c, """
					INSERT INTO treasury_movement (tenant_id, company_id, treasury_account_id, kind, amount)
					VALUES (%d, %d, %d, 'TRANSFER_OUT', -50) RETURNING id""".formatted(s.tenant().tenantId(), company,
					cash));
			fails(c, leg.formatted(bank, "TRANSFER_IN", "40", first), "INVALID_TRANSFER", "opposite amounts");
			fails(c, leg.formatted(cash, "TRANSFER_IN", "50", first), "INVALID_TRANSFER", "different accounts");
			fails(c, leg.formatted(bank, "TRANSFER_OUT", "-50", first), "INVALID_TRANSFER", "TRANSFER_OUT and one");
			fails(c, leg.formatted(bank, "OTHER_IN", "50", first), "INVALID_TRANSFER", "TRANSFER_OUT and one");
			fails(c, leg.formatted(bank, "TRANSFER_OUT", "-300", in), "INVALID_TRANSFER", "already the second leg");
			fails(c, leg.formatted(bank, "TRANSFER_IN", "1000", opening), "INVALID_TRANSFER", "TRANSFER_OUT and one");
			long second = single(c, leg.formatted(bank, "TRANSFER_IN", "50", first));
			assertThat(second).isPositive();
			c.rollback();
		}
		assertThat(db.sql("SELECT COUNT(*) FROM stock_move WHERE company_id = ?").param(company).query(Long.class)
			.single()).as("everything rolled back").isEqualTo(movesBefore);
		assertThat(db.sql("SELECT COUNT(*) FROM treasury_movement WHERE company_id = ?").param(company)
			.query(Long.class).single()).isEqualTo(movementsBefore);
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo(BigDecimal.TEN);
	}

	/** Runs {@code sql} in a savepoint and expects it to fail with these words in the message (or the detail). */
	private static void fails(Connection c, String sql, String code, String detail) throws SQLException {
		Savepoint savepoint = c.setSavepoint();
		try (PreparedStatement st = c.prepareStatement(sql)) {
			st.execute();
			fail("expected a refusal (" + code + ", " + detail + ") for: " + sql);
		}
		catch (SQLException ex) {
			String all = String.valueOf(ex.getMessage());
			for (String word : code == null ? List.of(detail) : List.of(code, detail)) {
				assertThat(all).as(sql).contains(word);
			}
		}
		finally {
			c.rollback(savepoint);
		}
	}

	private static void ok(Connection c, String sql) throws SQLException {
		try (PreparedStatement st = c.prepareStatement(sql)) {
			st.execute();
		}
	}

	private static long single(Connection c, String sql) throws SQLException {
		try (PreparedStatement st = c.prepareStatement(sql); ResultSet rs = st.executeQuery()) {
			assertThat(rs.next()).as(sql).isTrue();
			long value = rs.getLong(1);
			assertThat(rs.next()).as("one row: " + sql).isFalse();
			return value;
		}
	}

}
