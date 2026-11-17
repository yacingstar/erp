package dz.erp.backend.shared.persistence;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;

import org.springframework.jdbc.core.support.AbstractSqlTypeValue;

/**
 * A Java list as ONE PostgreSQL array parameter (for {@code = ANY(:ids)} or {@code unnest(:ids, :values)}), with
 * JdbcClient / JdbcTemplate. Unlike {@code IN (:ids)}, the SQL text stays the same whatever the list size, and
 * several arrays can be unnested side by side to join Java data (e.g. another module's product list) with a table.
 */
public final class SqlArrays {

	private SqlArrays() {
	}

	public static AbstractSqlTypeValue bigint(Collection<Long> values) {
		Long[] array = values.toArray(Long[]::new);
		return array("bigint", array);
	}

	public static AbstractSqlTypeValue numeric(Collection<BigDecimal> values) {
		BigDecimal[] array = values.toArray(BigDecimal[]::new);
		return array("numeric", array);
	}

	public static AbstractSqlTypeValue text(Collection<String> values) {
		String[] array = values.toArray(String[]::new);
		return array("text", array);
	}

	/** Dates (null elements allowed), sent as java.sql.Date: the driver knows them in arrays. */
	public static AbstractSqlTypeValue date(Collection<LocalDate> values) {
		java.sql.Date[] array = values.stream().map(d -> d == null ? null : java.sql.Date.valueOf(d))
			.toArray(java.sql.Date[]::new);
		return array("date", array);
	}

	public static AbstractSqlTypeValue bool(Collection<Boolean> values) {
		Boolean[] array = values.toArray(Boolean[]::new);
		return array("boolean", array);
	}

	private static AbstractSqlTypeValue array(String type, Object[] values) {
		return new AbstractSqlTypeValue() {
			@Override
			protected Object createTypeValue(Connection connection, int sqlType, String typeName) throws SQLException {
				return connection.createArrayOf(type, values);
			}
		};
	}

}
