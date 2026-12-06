package dz.erp.backend.shared.logging;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * One INFO line per important business action: {@code event=document_validated type=INVOICE id=12 number=FA-...}.
 * The request id, tenant, user and company come from the MDC (see RequestIdFilter / CurrentUserFilter).
 * <p>
 * Inside an active transaction the line is written AFTER COMMIT: a rolled-back action is never logged as done.
 * Without a transaction it is written at once.
 * <p>
 * Fields: ONLY ids, numbers, codes and counts. Never names, phones, e-mails, amounts, passwords or request bodies
 * (logs are kept on the server and read by ops; they are not the audit trail - audit_log is).
 */
public final class BusinessLog {

	private static final Logger logger = LoggerFactory.getLogger(BusinessLog.class);

	private BusinessLog() {
	}

	/** {@code fields} keeps its iteration order in the line (use LinkedHashMap or Map.of for one or two keys). */
	public static void log(String event, Map<String, Object> fields) {
		String line = format(event, fields);
		if (TransactionSynchronizationManager.isSynchronizationActive()
				&& TransactionSynchronizationManager.isActualTransactionActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					logger.info(line);
				}
			});
		}
		else {
			logger.info(line);
		}
	}

	/** Convenience: key, value, key, value... (keeps the order, accepts null values). */
	public static void log(String event, Object... keyValues) {
		if (keyValues.length % 2 != 0) {
			throw new IllegalArgumentException("key, value pairs expected");
		}
		Map<String, Object> fields = new java.util.LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			fields.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
		}
		log(event, fields);
	}

	static String format(String event, Map<String, Object> fields) {
		StringBuilder line = new StringBuilder("event=").append(clean(event));
		if (fields != null) {
			fields.forEach((key, value) -> line.append(' ').append(clean(key)).append('=').append(clean(value)));
		}
		return line.toString();
	}

	/** No spaces or line breaks inside a value: one action = one line, "key=value" stays easy to grep. */
	private static String clean(Object value) {
		if (value == null) {
			return "-";
		}
		String text = String.valueOf(value);
		return text.isEmpty() ? "-" : text.replaceAll("[\\s=]", "_");
	}

}
