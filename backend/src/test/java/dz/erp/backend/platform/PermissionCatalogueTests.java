package dz.erp.backend.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.auth.LoginIdentifiers;

/** The permission catalogue and the default roles (no Spring, no database). */
class PermissionCatalogueTests {

	@Test
	void codesAreUniqueAndWellFormed() {
		List<String> codes = Arrays.stream(Permission.values()).map(Permission::code).toList();
		assertThat(codes).doesNotHaveDuplicates()
			.allMatch(code -> code.matches("[a-z]+(\\.[a-z_]+)+"), "lower-case dotted code")
			.allMatch(code -> code.length() <= 64);
		for (Permission permission : Permission.values()) {
			assertThat(Permission.fromCode(permission.code())).contains(permission);
			assertThat(permission.code()).startsWith(switch (permission.group()) {
				case MASTERDATA -> "masterdata.";
				case SALES -> "sales.";
				case PURCHASES -> "purchases.";
				case STOCK -> "stock.";
				case PAYMENTS -> permission.code().startsWith("treasury.") ? "treasury." : "payments.";
				case PLATFORM -> "platform.";
				case REPORTS -> "reports.";
			});
		}
		assertThat(Permission.fromCode("does.not.exist")).isEmpty();
	}

	@Test
	void ownerHasEverythingManagerAlmost() {
		assertThat(SystemRole.OWNER.permissions()).isEqualTo(EnumSet.allOf(Permission.class));
		assertThat(SystemRole.MANAGER.permissions()).contains(Permission.COST_PRICE_VIEW)
			.doesNotContain(Permission.USERS_MANAGE, Permission.SETTINGS_EDIT);
	}

	@Test
	void cashiersSalespeopleAndWarehouseKeepersDoNotSeeCostPrices() {
		for (SystemRole role : List.of(SystemRole.CASHIER, SystemRole.SALESPERSON, SystemRole.WAREHOUSE_KEEPER)) {
			assertThat(role.permissions()).as(role.displayName())
				.doesNotContain(Permission.COST_PRICE_VIEW, Permission.REPORTS_MARGINS, Permission.USERS_MANAGE);
		}
		assertThat(SystemRole.CASHIER.permissions()).contains(Permission.COUNTER_SALE, Permission.CASH_SESSION_MANAGE);
	}

	@Test
	void roleNamesAreTheFrenchNames() {
		assertThat(Arrays.stream(SystemRole.values()).map(SystemRole::displayName))
			.containsExactly("Propriétaire", "Gérant", "Caissier", "Magasinier", "Commercial");
	}

	@Test
	void loginsAreNormalized() {
		assertThat(LoginIdentifiers.normalizeLogin("0550 12 34 56")).isEqualTo("+213550123456");
		assertThat(LoginIdentifiers.normalizeLogin("00213550123456")).isEqualTo("+213550123456");
		assertThat(LoginIdentifiers.normalizeLogin("213-550-12-34-56")).isEqualTo("+213550123456");
		assertThat(LoginIdentifiers.normalizeLogin("+33 6 12 34 56 78")).isEqualTo("+33612345678");
		assertThat(LoginIdentifiers.normalizeLogin(" Karim@Example.DZ ")).isEqualTo("karim@example.dz");
		assertThat(LoginIdentifiers.normalizePhone("abc")).isEmpty();
		assertThat(LoginIdentifiers.normalizePhone("055")).isEmpty();
	}

}
