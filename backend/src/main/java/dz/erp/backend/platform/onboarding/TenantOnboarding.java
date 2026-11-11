package dz.erp.backend.platform.onboarding;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.access.SystemRole;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Creates a new tenant with everything it needs to start, on a JDBC connection whose transaction the caller
 * controls (the caller commits, or rolls back on any error: all or nothing).
 * <p>
 * The connection belongs to the OWNER role; the first statement switches the transaction to {@code erp_admin}
 * ({@code SET LOCAL ROLE}), a role with no superuser and no BYPASSRLS power (see V12). Then:
 * <ol>
 *   <li>{@code platform_create_tenant()} creates the tenant and sets app.tenant_id = the new tenant for this
 *       transaction;</li>
 *   <li>every other row is inserted under Row-Level Security, as that tenant (exactly like the app does).</li>
 * </ol>
 * created_by is left NULL on these rows: they are created by the platform, not by a user.
 */
class TenantOnboarding {

	static final String ADMIN_ROLE = "erp_admin";

	static final String MAIN_DEPOT_CODE = "PRIN";

	/** Legal numbering series created for the current year: doc_type and prefix code. */
	static final List<String[]> DOCUMENT_SEQUENCES = List.of(
			new String[] { "SALES_PROFORMA", "PF" },
			new String[] { "SALES_DELIVERY", "BL" },
			new String[] { "SALES_INVOICE", "FA" },
			new String[] { "SALES_CREDIT_NOTE", "AV" },
			new String[] { "PURCHASE_ORDER", "BC" },
			new String[] { "PURCHASE_RECEIPT", "BR" },
			new String[] { "PURCHASE_INVOICE", "FF" },
			new String[] { "PURCHASE_CREDIT_NOTE", "AF" },
			new String[] { "STOCK_TRANSFER", "TR" },
			new String[] { "INVENTORY_COUNT", "INV" },
			new String[] { "PAYMENT_IN", "RC" },
			new String[] { "PAYMENT_OUT", "DC" });

	/** No 0/O, 1/l/I: the password is read on a screen and typed by hand. */
	private static final String PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

	private static final int PASSWORD_LENGTH = 12;

	private static final SecureRandom RANDOM = new SecureRandom();

	record Result(long tenantId, long companyId, long depotId, long ownerUserId, String ownerPhone, String ownerEmail,
			String ownerPassword, int year, List<String> roles) {
	}

	private final JdbcClient jdbc;

	private final PasswordEncoder passwordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	/** @param connection auto-commit OFF; the caller commits / rolls back */
	TenantOnboarding(Connection connection) {
		this.jdbc = JdbcClient.create(new SingleConnectionDataSource(connection, true));
	}

	Result onboard(OnboardingRequest request, int year) {
		switchToAdminRole();

		// ---------- tenant (also sets app.tenant_id for the rest of the transaction) ----------
		long tenantId = jdbc.sql("SELECT platform_create_tenant(?, CAST(? AS date))")
			.param(request.tenantName())
			.param(request.subscriptionUntil())
			.query(Long.class)
			.single();

		// ---------- company + main depot ----------
		long companyId = insertReturningId("INSERT INTO company (tenant_id, legal_name) VALUES (?, ?) RETURNING id",
				tenantId, request.companyName());
		long depotId = insertReturningId("""
				INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, ?, 'Dépôt principal') RETURNING id
				""", tenantId, companyId, MAIN_DEPOT_CODE);

		// ---------- owner user (random password, stored as bcrypt only) ----------
		String password = randomPassword();
		long ownerId = insertReturningId("""
				INSERT INTO app_user (tenant_id, full_name, phone, email, password_hash, is_owner)
				VALUES (?, ?, ?, ?, ?, TRUE) RETURNING id
				""", tenantId, request.ownerName(), request.ownerPhone(), request.ownerEmail(),
				passwordEncoder.encode(password));

		// ---------- system roles + permissions ----------
		List<String> roles = new ArrayList<>();
		long ownerRoleId = 0;
		for (SystemRole role : SystemRole.values()) {
			long roleId = insertReturningId("INSERT INTO role (tenant_id, name, is_system) VALUES (?, ?, TRUE) RETURNING id",
					tenantId, role.displayName());
			for (String code : role.permissions().stream().map(Permission::code).sorted().toList()) {
				jdbc.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, ?)")
					.params(tenantId, roleId, code)
					.update();
			}
			if (role == SystemRole.OWNER) {
				ownerRoleId = roleId;
			}
			roles.add(role.displayName());
		}
		// The owner sees everything through is_owner; this row only makes the access list complete.
		jdbc.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, NULL, ?)")
			.params(tenantId, ownerId, companyId, ownerRoleId)
			.update();

		// ---------- TVA rates ----------
		insertTaxRate(tenantId, companyId, "TVA19", "TVA 19%", "19.00");
		insertTaxRate(tenantId, companyId, "TVA9", "TVA 9%", "9.00");
		insertTaxRate(tenantId, companyId, "EXO", "Exonéré", "0.00");

		// ---------- units ----------
		insertUnit(tenantId, companyId, "PCS", "Pièce", "قطعة");
		insertUnit(tenantId, companyId, "KG", "Kilogramme", "كيلوغرام");
		insertUnit(tenantId, companyId, "L", "Litre", "لتر");
		insertUnit(tenantId, companyId, "M", "Mètre", "متر");

		// ---------- price levels (Gros = default) ----------
		long grosId = insertPriceLevel(tenantId, companyId, "Gros", 1, true);
		insertPriceLevel(tenantId, companyId, "Demi-gros", 2, false);
		insertPriceLevel(tenantId, companyId, "Détail", 3, false);

		// ---------- counter-sale customer ----------
		jdbc.sql("""
				INSERT INTO customer (tenant_id, company_id, code, name, price_level_id)
				VALUES (?, ?, 'COMPTOIR', 'Client comptoir', ?)
				""")
			.params(tenantId, companyId, grosId)
			.update();

		// ---------- cash box of the main depot ----------
		jdbc.sql("""
				INSERT INTO treasury_account (tenant_id, company_id, code, name, kind, depot_id)
				VALUES (?, ?, 'CAISSE', 'Caisse principale', 'CASH', ?)
				""")
			.params(tenantId, companyId, depotId)
			.update();

		// ---------- legal numbering (company-wide series, current year) ----------
		for (String[] sequence : DOCUMENT_SEQUENCES) {
			jdbc.sql("""
					INSERT INTO document_sequence (tenant_id, company_id, depot_id, doc_type, year, prefix)
					VALUES (?, ?, NULL, ?, ?, ?)
					""")
				.params(tenantId, companyId, sequence[0], year, sequence[1] + "-" + year + "-")
				.update();
		}

		return new Result(tenantId, companyId, depotId, ownerId, request.ownerPhone(), request.ownerEmail(), password,
				year, List.copyOf(roles));
	}

	/** From here the transaction runs as erp_admin (until COMMIT/ROLLBACK). */
	private void switchToAdminRole() {
		jdbc.sql("SET LOCAL ROLE " + ADMIN_ROLE).update();
		String current = jdbc.sql("SELECT current_user").query(String.class).single();
		if (!ADMIN_ROLE.equals(current)) {
			throw new IllegalStateException("expected to run as " + ADMIN_ROLE + ", running as " + current);
		}
	}

	private long insertReturningId(String sql, Object... params) {
		return jdbc.sql(sql).params(params).query(Long.class).single();
	}

	private void insertTaxRate(long tenantId, long companyId, String code, String name, String rate) {
		jdbc.sql("INSERT INTO tax_rate (tenant_id, company_id, code, name, rate) VALUES (?, ?, ?, ?, ?)")
			.params(tenantId, companyId, code, name, new BigDecimal(rate))
			.update();
	}

	private void insertUnit(long tenantId, long companyId, String code, String nameFr, String nameAr) {
		jdbc.sql("INSERT INTO unit (tenant_id, company_id, code, name_fr, name_ar) VALUES (?, ?, ?, ?, ?)")
			.params(tenantId, companyId, code, nameFr, nameAr)
			.update();
	}

	private long insertPriceLevel(long tenantId, long companyId, String name, int sortOrder, boolean isDefault) {
		return insertReturningId("""
				INSERT INTO price_level (tenant_id, company_id, name, sort_order, is_default)
				VALUES (?, ?, ?, ?, ?) RETURNING id
				""", tenantId, companyId, name, sortOrder, isDefault);
	}

	static String randomPassword() {
		StringBuilder password = new StringBuilder(PASSWORD_LENGTH);
		for (int i = 0; i < PASSWORD_LENGTH; i++) {
			password.append(PASSWORD_ALPHABET.charAt(RANDOM.nextInt(PASSWORD_ALPHABET.length())));
		}
		return password.toString();
	}

}
