package dz.erp.backend.payments.treasury;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * Where money is kept (BLUEPRINT Group 6): a cash box ({@code CASH}, always in a depot: application rule), a bank
 * account ({@code BANK}) or a postal account ({@code CCP}). Master data: archived, never deleted. Its balance is never
 * stored: it is the sum of its treasury_movement rows ({@link TreasuryLedger#balance}).
 */
@Entity
@Table(name = "treasury_account")
public class TreasuryAccount extends ArchivableEntity {

	public static final String CASH = "CASH";

	public static final String BANK = "BANK";

	public static final String CCP = "CCP";

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	/** Can't change once created (a cash box never becomes a bank account: its movements and sessions stay). */
	@Column(name = "kind", nullable = false, updatable = false)
	private String kind;

	@Column(name = "depot_id")
	private Long depotId;

	@Column(name = "bank_name")
	private String bankName;

	@Column(name = "account_number")
	private String accountNumber;

	/** CHAR(3), database default 'DZD' (v1: DZD only). */
	@Generated
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", length = 3, insertable = false, updatable = false)
	private String currency;

	protected TreasuryAccount() {
	}

	TreasuryAccount(CompanyScope scope, String kind) {
		super(scope);
		this.kind = kind;
	}

	void change(String code, String name, Long depotId, String bankName, String accountNumber) {
		this.code = code;
		this.name = name;
		this.depotId = depotId;
		this.bankName = bankName;
		this.accountNumber = accountNumber;
	}

	public boolean isCash() {
		return CASH.equals(kind);
	}

	/** A BANK or CCP account: where cheques are deposited, transfers and cards arrive. */
	public boolean isBankLike() {
		return BANK.equals(kind) || CCP.equals(kind);
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public String getKind() {
		return kind;
	}

	public Long getDepotId() {
		return depotId;
	}

	public String getBankName() {
		return bankName;
	}

	public String getAccountNumber() {
		return accountNumber;
	}

	public String getCurrency() {
		return currency;
	}

}
