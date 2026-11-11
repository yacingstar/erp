package dz.erp.backend.shared.time;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Business dates are Algerian dates: "today" for a subscription end date or a document year is the date in
 * Algiers, whatever the server's time zone is (the VPS may run in UTC or in Europe).
 */
public final class AlgeriaTime {

	public static final ZoneId ZONE = ZoneId.of("Africa/Algiers");

	private AlgeriaTime() {
	}

	public static LocalDate today() {
		return LocalDate.now(ZONE);
	}

}
