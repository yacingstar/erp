package dz.erp.backend.platform;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The permission catalogue, fixed in Java (BLUEPRINT Group 1: "permission codes fixed in Java").
 * <p>
 * The {@link #code()} is what is stored in {@code role_permission.permission} and what Spring Security uses as the
 * authority, so it must NEVER change once released (rename the Java constant if needed, never the code).
 * Use it in controllers / services: {@code @PreAuthorize("hasAuthority('sales.create')")}.
 * <p>
 * Permissions are given for ONE company (the current one): a user may be cashier in one company and manager in
 * another. The tenant owner has all of them in every company.
 */
public enum Permission {

	// ---------- master data ----------
	MASTERDATA_VIEW(PermissionGroup.MASTERDATA, "masterdata.view",
			"Voir les produits, clients, fournisseurs, familles, unités, taux de TVA"),
	MASTERDATA_EDIT(PermissionGroup.MASTERDATA, "masterdata.edit",
			"Créer / modifier / archiver les produits, clients, fournisseurs, familles, unités"),
	PRICES_EDIT(PermissionGroup.MASTERDATA, "masterdata.prices.edit",
			"Modifier les prix de vente (niveaux gros / demi-gros / détail)"),
	COST_PRICE_VIEW(PermissionGroup.MASTERDATA, "masterdata.cost.view",
			"Voir les prix de revient (CMUP), les coûts d'achat et les marges"),

	// ---------- sales ----------
	SALES_VIEW(PermissionGroup.SALES, "sales.view", "Voir les proformas, BL, factures et avoirs"),
	SALES_CREATE(PermissionGroup.SALES, "sales.create", "Créer / modifier / supprimer les brouillons de vente"),
	SALES_VALIDATE(PermissionGroup.SALES, "sales.validate", "Valider une proforma, un BL ou une facture"),
	SALES_CANCEL(PermissionGroup.SALES, "sales.cancel", "Annuler une proforma ou un BL validé"),
	SALES_CREDIT_NOTE(PermissionGroup.SALES, "sales.credit_note", "Créer et valider les avoirs et retours clients"),
	SALES_PRICE_OVERRIDE(PermissionGroup.SALES, "sales.price_override",
			"Changer le prix ou la remise sur une ligne de vente"),
	SALES_CREDIT_OVERRIDE(PermissionGroup.SALES, "sales.credit_override",
			"Valider une vente qui dépasse le plafond de crédit du client"),
	COUNTER_SALE(PermissionGroup.SALES, "sales.counter", "Vente comptoir (créer, valider et encaisser)"),

	// ---------- purchases ----------
	PURCHASES_VIEW(PermissionGroup.PURCHASES, "purchases.view",
			"Voir les bons de commande, réceptions, factures et avoirs fournisseurs"),
	PURCHASES_CREATE(PermissionGroup.PURCHASES, "purchases.create", "Créer / modifier / supprimer les brouillons d'achat"),
	PURCHASES_VALIDATE(PermissionGroup.PURCHASES, "purchases.validate",
			"Valider un bon de commande, une réception ou une facture fournisseur"),
	PURCHASES_CANCEL(PermissionGroup.PURCHASES, "purchases.cancel", "Annuler un bon de commande ou une réception validés"),
	PURCHASES_CREDIT_NOTE(PermissionGroup.PURCHASES, "purchases.credit_note",
			"Créer et valider les avoirs et retours fournisseurs"),

	// ---------- stock ----------
	STOCK_VIEW(PermissionGroup.STOCK, "stock.view", "Voir le stock par dépôt et l'historique des mouvements"),
	STOCK_ADJUST(PermissionGroup.STOCK, "stock.adjust", "Saisir le stock initial et les ajustements"),
	STOCK_TRANSFER(PermissionGroup.STOCK, "stock.transfer", "Créer et valider les transferts entre dépôts"),
	STOCK_COUNT(PermissionGroup.STOCK, "stock.count", "Créer et valider les inventaires"),

	// ---------- payments & treasury ----------
	PAYMENTS_VIEW(PermissionGroup.PAYMENTS, "payments.view",
			"Voir les règlements, les créances / dettes et les relevés clients / fournisseurs"),
	PAYMENTS_RECEIVE(PermissionGroup.PAYMENTS, "payments.receive", "Encaisser un règlement client"),
	PAYMENTS_PAY(PermissionGroup.PAYMENTS, "payments.pay", "Payer un fournisseur"),
	PAYMENTS_CANCEL(PermissionGroup.PAYMENTS, "payments.cancel",
			"Annuler un règlement, marquer un chèque / une traite impayé"),
	TREASURY_VIEW(PermissionGroup.PAYMENTS, "treasury.view", "Voir les comptes de trésorerie et leurs soldes"),
	TREASURY_EDIT(PermissionGroup.PAYMENTS, "treasury.edit",
			"Gérer les comptes de trésorerie et les virements entre comptes"),
	CASH_SESSION_MANAGE(PermissionGroup.PAYMENTS, "treasury.cash_session", "Ouvrir et clôturer une session de caisse"),

	// ---------- platform ----------
	USERS_MANAGE(PermissionGroup.PLATFORM, "platform.users.manage", "Gérer les utilisateurs, rôles et accès"),
	SETTINGS_EDIT(PermissionGroup.PLATFORM, "platform.settings.edit",
			"Modifier la société, les dépôts, la numérotation, la TVA et le droit de timbre"),
	AUDIT_VIEW(PermissionGroup.PLATFORM, "platform.audit.view", "Voir le journal d'audit"),

	// ---------- reports ----------
	REPORTS_SALES(PermissionGroup.REPORTS, "reports.sales", "Rapports de ventes (journalier, top produits / clients)"),
	REPORTS_MARGINS(PermissionGroup.REPORTS, "reports.margins", "Rapports de marges (utilise les prix de revient)"),
	REPORTS_STOCK(PermissionGroup.REPORTS, "reports.stock", "Rapports de stock et valeur du stock"),
	REPORTS_FINANCE(PermissionGroup.REPORTS, "reports.finance", "Créances, balance âgée, récapitulatif TVA"),
	ACCOUNTING_EXPORT(PermissionGroup.REPORTS, "reports.accounting_export",
			"Export comptable (Excel / CSV des factures et règlements)");

	private static final Map<String, Permission> BY_CODE = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(Permission::code, Function.identity()));

	private final PermissionGroup group;

	private final String code;

	private final String descriptionFr;

	Permission(PermissionGroup group, String code, String descriptionFr) {
		this.group = group;
		this.code = code;
		this.descriptionFr = descriptionFr;
	}

	public PermissionGroup group() {
		return group;
	}

	/** Stable code: stored in role_permission and used as the Spring Security authority. */
	public String code() {
		return code;
	}

	public String descriptionFr() {
		return descriptionFr;
	}

	/** The permission with this code; empty for an unknown (e.g. removed) code. */
	public static Optional<Permission> fromCode(String code) {
		return Optional.ofNullable(BY_CODE.get(code));
	}

}
