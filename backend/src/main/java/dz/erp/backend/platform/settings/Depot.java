package dz.erp.backend.platform.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A depot (store or warehouse) of the company: it holds stock. */
@Entity
@Table(name = "depot")
public class Depot extends ArchivableEntity {

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "address")
	private String address;

	@Column(name = "wilaya")
	private String wilaya;

	@Column(name = "phone")
	private String phone;

	protected Depot() {
	}

	Depot(CompanyScope scope, DepotDto.Request request) {
		super(scope);
		apply(request);
	}

	void apply(DepotDto.Request r) {
		this.code = r.code();
		this.name = r.name();
		this.address = r.address();
		this.wilaya = r.wilaya();
		this.phone = r.phone();
	}

	DepotDto.Response toResponse() {
		return new DepotDto.Response(getId(), code, name, address, wilaya, phone, isActive());
	}

	public String getCode() {
		return code;
	}

}
