package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.support.AbstractSqlTypeValue;

/**
 * The batch reads and writes of the customer and supplier imports (prompt 25 item 0c, same path as the product import
 * of prompt 24): {@value #CHUNK} rows per statement, {@code INSERT ... SELECT FROM unnest(arrays) RETURNING id, code}
 * and {@code UPDATE ... FROM unnest(arrays)}, instead of one JPA save (and one SELECT on update) per row.
 * <p>
 * Same result as the JPA path: a new partner gets every column of its row, {@code active}, version 1, created_* /
 * updated_* = now + the importing user; an updated one gets the merged values computed by the importer (empty cells =
 * current values), version + 1, updated_* = now + the user. The code never changes. Runs in the import's ONE
 * transaction (all or nothing). The table name is one of two constants, never user input.
 */
final class PartnerWrites {

	/** Rows per statement. */
	static final int CHUNK = 1000;

	/** The columns of {@link PartnerFields}, in this order, shared by customer and supplier. */
	private static final List<String> COMMON = List.of("code", "name", "contact_name", "address", "wilaya", "commune",
			"phone", "phone2", "email", "rc", "nif", "nis", "ai", "payment_terms_days", "notes");

	/** A column of one table only (customer: tax_regime, ...), with one value per row. */
	record Extra(String column, AbstractSqlTypeValue values) {

		static Extra text(String column, List<String> values) {
			return new Extra(column, SqlArrays.text(values));
		}

		static Extra bigint(String column, List<Long> values) {
			return new Extra(column, SqlArrays.bigint(values));
		}

		static Extra numeric(String column, List<BigDecimal> values) {
			return new Extra(column, SqlArrays.numeric(values));
		}

		static Extra bool(String column, List<Boolean> values) {
			return new Extra(column, SqlArrays.bool(values));
		}

	}

	private PartnerWrites() {
	}

	/**
	 * Call once before the batch statements, in the import's transaction. The same UPDATE ... FROM unnest(...) runs once
	 * per chunk; after 5 runs PostgreSQL switches a prepared statement to a "generic" plan that guesses 10 rows for
	 * unnest (and 1 for a table just filled): a nested loop that compared 20 000 x 1 000 rows, 6 s per chunk (measured,
	 * prompt 25). A custom plan sees the real array size and hashes (25 ms). {@code set_config(..., true)} = this
	 * transaction only.
	 */
	static void useCustomPlans(JdbcClient jdbc) {
		jdbc.sql("SELECT set_config('plan_cache_mode', 'force_custom_plan', true)").query().listOfRows();
	}

	/** SELECT list of the common columns, for {@link #fields(ResultSet)}. */
	static String commonColumns() {
		return String.join(", ", COMMON);
	}

	/** The shared fields of one row read with {@link #commonColumns()}. */
	static PartnerFields fields(ResultSet rs) throws SQLException {
		return new PartnerFields(rs.getString("code"), rs.getString("name"), rs.getString("contact_name"),
				rs.getString("address"), rs.getString("wilaya"), rs.getString("commune"), rs.getString("phone"),
				rs.getString("phone2"), rs.getString("email"), rs.getString("rc"), rs.getString("nif"), rs.getString("nis"),
				rs.getString("ai"), rs.getInt("payment_terms_days"), rs.getString("notes"));
	}

	/** Inserts the rows; returns code → new id. */
	static Map<String, Long> insert(JdbcClient jdbc, String table, CompanyScope scope, Long user, List<PartnerFields> rows,
			List<Extra> extras) {
		Map<String, Long> idByCode = new HashMap<>();
		if (rows.isEmpty()) {
			return idByCode;
		}
		List<String> columns = columns(extras);
		JdbcClient.StatementSpec sql = jdbc.sql("INSERT INTO " + table + " (tenant_id, company_id, "
				+ String.join(", ", columns) + ", active, version, created_by, updated_by)"
				+ " SELECT :tenant, :company, " + prefixed("r.", columns) + ", TRUE, 1, :user, :user"
				+ " FROM unnest(" + prefixed(":c", indexes(columns.size())) + ") AS r(" + String.join(", ", columns) + ")"
				+ " RETURNING id, code")
			.param("tenant", scope.tenantId().value())
			.param("company", scope.companyId())
			.param("user", user, Types.BIGINT);
		sql = bind(sql, rows, extras);
		sql.query((rs, i) -> idByCode.put(rs.getString("code"), rs.getLong("id"))).list();
		return idByCode;
	}

	/** Updates the rows {@code ids} (same order as {@code rows}) with their merged values; the code is kept. */
	static void update(JdbcClient jdbc, String table, CompanyScope scope, Long user, List<Long> ids,
			List<PartnerFields> rows, List<Extra> extras) {
		if (rows.isEmpty()) {
			return;
		}
		List<String> columns = columns(extras);
		List<String> sets = new ArrayList<>();
		for (String column : columns) {
			if (!column.equals("code")) {
				sets.add(column + " = r." + column);
			}
		}
		JdbcClient.StatementSpec sql = jdbc.sql("UPDATE " + table + " t SET " + String.join(", ", sets)
				+ ", version = t.version + 1, updated_at = now(), updated_by = :user"
				+ " FROM unnest(:ids, " + prefixed(":c", indexes(columns.size())) + ") AS r(id, "
				+ String.join(", ", columns) + ")"
				+ " WHERE t.company_id = :company AND t.id = r.id")
			.param("company", scope.companyId())
			.param("user", user, Types.BIGINT)
			.param("ids", SqlArrays.bigint(ids));
		bind(sql, rows, extras).update();
	}

	private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec sql, List<PartnerFields> rows,
			List<Extra> extras) {
		List<AbstractSqlTypeValue> arrays = new ArrayList<>(List.of(
				text(rows, PartnerFields::code), text(rows, PartnerFields::name), text(rows, PartnerFields::contactName),
				text(rows, PartnerFields::address), text(rows, PartnerFields::wilaya), text(rows, PartnerFields::commune),
				text(rows, PartnerFields::phone), text(rows, PartnerFields::phone2), text(rows, PartnerFields::email),
				text(rows, PartnerFields::rc), text(rows, PartnerFields::nif), text(rows, PartnerFields::nis),
				text(rows, PartnerFields::ai),
				SqlArrays.bigint(rows.stream().map(f -> (long) f.paymentTermsDays()).toList()),
				text(rows, PartnerFields::notes)));
		extras.forEach(extra -> arrays.add(extra.values()));
		for (int i = 0; i < arrays.size(); i++) {
			sql = sql.param("c" + i, arrays.get(i));
		}
		return sql;
	}

	private static AbstractSqlTypeValue text(List<PartnerFields> rows, Function<PartnerFields, String> field) {
		return SqlArrays.text(rows.stream().map(field).toList());
	}

	private static List<String> columns(List<Extra> extras) {
		List<String> columns = new ArrayList<>(COMMON);
		extras.forEach(extra -> columns.add(extra.column()));
		return columns;
	}

	private static List<String> indexes(int count) {
		List<String> list = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			list.add(Integer.toString(i));
		}
		return list;
	}

	private static String prefixed(String prefix, Collection<String> names) {
		return String.join(", ", names.stream().map(name -> prefix + name).toList());
	}

}
