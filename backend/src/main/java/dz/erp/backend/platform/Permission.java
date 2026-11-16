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
			"Voir les produits, clients, fournisseurs, familles, unités, taux de TVA",
			"عرض المنتجات والزبائن والموردين والعائلات والوحدات ونسب الرسم على القيمة المضافة"),
	MASTERDATA_EDIT(PermissionGroup.MASTERDATA, "masterdata.edit",
			"Créer / modifier / archiver les produits, clients, fournisseurs, familles, unités",
			"إنشاء / تعديل / أرشفة المنتجات والزبائن والموردين والعائلات والوحدات"),
	PRICES_EDIT(PermissionGroup.MASTERDATA, "masterdata.prices.edit",
			"Modifier les prix de vente (niveaux gros / demi-gros / détail)",
			"تعديل أسعار البيع (الجملة / نصف الجملة / التجزئة)"),
	COST_PRICE_VIEW(PermissionGroup.MASTERDATA, "masterdata.cost.view",
			"Voir les prix de revient (CMUP), les coûts d'achat et les marges",
			"عرض سعر التكلفة (CMUP) وتكاليف الشراء والهوامش"),

	// ---------- sales ----------
	SALES_VIEW(PermissionGroup.SALES, "sales.view", "Voir les proformas, BL, factures et avoirs",
			"عرض الفواتير الشكلية ووصولات التسليم والفواتير والإشعارات الدائنة"),
	SALES_CREATE(PermissionGroup.SALES, "sales.create", "Créer / modifier / supprimer les brouillons de vente",
			"إنشاء / تعديل / حذف مسودات البيع"),
	SALES_VALIDATE(PermissionGroup.SALES, "sales.validate", "Valider une proforma, un BL ou une facture",
			"المصادقة على فاتورة شكلية أو وصل تسليم أو فاتورة"),
	SALES_CANCEL(PermissionGroup.SALES, "sales.cancel", "Annuler une proforma ou un BL validé",
			"إلغاء فاتورة شكلية أو وصل تسليم مصادق عليه"),
	SALES_CREDIT_NOTE(PermissionGroup.SALES, "sales.credit_note", "Créer et valider les avoirs et retours clients",
			"إنشاء والمصادقة على الإشعارات الدائنة ومرتجعات الزبائن"),
	SALES_PRICE_OVERRIDE(PermissionGroup.SALES, "sales.price_override",
			"Changer le prix ou la remise sur une ligne de vente",
			"تغيير السعر أو التخفيض في سطر البيع"),
	SALES_CREDIT_OVERRIDE(PermissionGroup.SALES, "sales.credit_override",
			"Valider une vente qui dépasse le plafond de crédit du client",
			"المصادقة على بيع يتجاوز سقف ائتمان الزبون"),
	COUNTER_SALE(PermissionGroup.SALES, "sales.counter", "Vente comptoir (créer, valider et encaisser)",
			"البيع في الشباك (إنشاء ومصادقة وتحصيل)"),

	// ---------- purchases ----------
	PURCHASES_VIEW(PermissionGroup.PURCHASES, "purchases.view",
			"Voir les bons de commande, réceptions, factures et avoirs fournisseurs",
			"عرض طلبيات الشراء والاستلامات وفواتير الموردين وإشعاراتهم الدائنة"),
	PURCHASES_CREATE(PermissionGroup.PURCHASES, "purchases.create", "Créer / modifier / supprimer les brouillons d'achat",
			"إنشاء / تعديل / حذف مسودات الشراء"),
	PURCHASES_VALIDATE(PermissionGroup.PURCHASES, "purchases.validate",
			"Valider un bon de commande, une réception ou une facture fournisseur",
			"المصادقة على طلبية شراء أو استلام أو فاتورة مورد"),
	PURCHASES_CANCEL(PermissionGroup.PURCHASES, "purchases.cancel", "Annuler un bon de commande ou une réception validés",
			"إلغاء طلبية شراء أو استلام مصادق عليه"),
	PURCHASES_CREDIT_NOTE(PermissionGroup.PURCHASES, "purchases.credit_note",
			"Créer et valider les avoirs et retours fournisseurs",
			"إنشاء والمصادقة على الإشعارات الدائنة ومرتجعات الموردين"),

	// ---------- stock ----------
	STOCK_VIEW(PermissionGroup.STOCK, "stock.view", "Voir le stock par dépôt et l'historique des mouvements",
			"عرض المخزون حسب المستودع وسجل الحركات"),
	STOCK_ADJUST(PermissionGroup.STOCK, "stock.adjust", "Saisir le stock initial et les ajustements",
			"إدخال المخزون الافتتاحي والتسويات"),
	STOCK_TRANSFER(PermissionGroup.STOCK, "stock.transfer", "Créer et valider les transferts entre dépôts",
			"إنشاء والمصادقة على التحويلات بين المستودعات"),
	STOCK_COUNT(PermissionGroup.STOCK, "stock.count", "Créer et valider les inventaires",
			"إنشاء والمصادقة على الجرد"),

	// ---------- payments & treasury ----------
	PAYMENTS_VIEW(PermissionGroup.PAYMENTS, "payments.view",
			"Voir les règlements, les créances / dettes et les relevés clients / fournisseurs",
			"عرض التسديدات والديون والمستحقات وكشوف حسابات الزبائن / الموردين"),
	PAYMENTS_RECEIVE(PermissionGroup.PAYMENTS, "payments.receive", "Encaisser un règlement client",
			"تحصيل تسديد من زبون"),
	PAYMENTS_PAY(PermissionGroup.PAYMENTS, "payments.pay", "Payer un fournisseur",
			"الدفع لمورد"),
	PAYMENTS_CANCEL(PermissionGroup.PAYMENTS, "payments.cancel",
			"Annuler un règlement, marquer un chèque / une traite impayé",
			"إلغاء تسديد، تسجيل شيك / سفتجة غير مدفوع"),
	TREASURY_VIEW(PermissionGroup.PAYMENTS, "treasury.view", "Voir les comptes de trésorerie et leurs soldes",
			"عرض حسابات الخزينة وأرصدتها"),
	TREASURY_EDIT(PermissionGroup.PAYMENTS, "treasury.edit",
			"Gérer les comptes de trésorerie et les virements entre comptes",
			"تسيير حسابات الخزينة والتحويلات بين الحسابات"),
	CASH_SESSION_MANAGE(PermissionGroup.PAYMENTS, "treasury.cash_session", "Ouvrir et clôturer une session de caisse",
			"فتح وإغلاق حصة الصندوق"),

	// ---------- platform ----------
	USERS_MANAGE(PermissionGroup.PLATFORM, "platform.users.manage", "Gérer les utilisateurs, rôles et accès",
			"تسيير المستخدمين والأدوار والصلاحيات"),
	SETTINGS_EDIT(PermissionGroup.PLATFORM, "platform.settings.edit",
			"Modifier la société, les dépôts, la numérotation, la TVA et le droit de timbre",
			"تعديل الشركة والمستودعات والترقيم والرسم على القيمة المضافة وحق الطابع"),
	SETTINGS_VIEW(PermissionGroup.PLATFORM, "platform.settings.view",
			"Voir les informations de la société, les dépôts et le droit de timbre (sans modifier)",
			"الاطلاع على معلومات الشركة والمستودعات وحق الطابع (دون تعديل)"),
	AUDIT_VIEW(PermissionGroup.PLATFORM, "platform.audit.view", "Voir le journal d'audit",
			"عرض سجل التدقيق"),

	// ---------- reports ----------
	REPORTS_SALES(PermissionGroup.REPORTS, "reports.sales", "Rapports de ventes (journalier, top produits / clients)",
			"تقارير المبيعات (يومية، أفضل المنتجات / الزبائن)"),
	REPORTS_MARGINS(PermissionGroup.REPORTS, "reports.margins", "Rapports de marges (utilise les prix de revient)",
			"تقارير الهوامش (تستعمل أسعار التكلفة)"),
	REPORTS_STOCK(PermissionGroup.REPORTS, "reports.stock", "Rapports de stock et valeur du stock",
			"تقارير المخزون وقيمة المخزون"),
	REPORTS_FINANCE(PermissionGroup.REPORTS, "reports.finance", "Créances, balance âgée, récapitulatif TVA",
			"المستحقات، الأرصدة حسب الأقدمية، ملخص الرسم على القيمة المضافة"),
	ACCOUNTING_EXPORT(PermissionGroup.REPORTS, "reports.accounting_export",
			"Export comptable (Excel / CSV des factures et règlements)",
			"التصدير المحاسبي (Excel / CSV للفواتير والتسديدات)");

	private static final Map<String, Permission> BY_CODE = Arrays.stream(values())
		.collect(Collectors.toUnmodifiableMap(Permission::code, Function.identity()));

	private final PermissionGroup group;

	private final String code;

	private final String descriptionFr;

	private final String descriptionAr;

	Permission(PermissionGroup group, String code, String descriptionFr, String descriptionAr) {
		this.group = group;
		this.code = code;
		this.descriptionFr = descriptionFr;
		this.descriptionAr = descriptionAr;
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

	/** Arabic description, shown by the role editor in Arabic (to be checked by a native speaker, BLUEPRINT). */
	public String descriptionAr() {
		return descriptionAr;
	}

	/** The permission with this code; empty for an unknown (e.g. removed) code. */
	public static Optional<Permission> fromCode(String code) {
		return Optional.ofNullable(BY_CODE.get(code));
	}

}
