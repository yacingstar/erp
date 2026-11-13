package dz.erp.backend.masterdata.importer;

import java.util.Arrays;

import dz.erp.backend.shared.web.Errors;

/** What is imported; {@link #path} is the name used in the URLs. */
enum ImportType {

	PRODUCTS("products", "Produits", "modele-produits.xlsx"),
	CUSTOMERS("customers", "Clients", "modele-clients.xlsx"),
	SUPPLIERS("suppliers", "Fournisseurs", "modele-fournisseurs.xlsx");

	final String path;

	final String sheetName;

	final String templateFileName;

	ImportType(String path, String sheetName, String templateFileName) {
		this.path = path;
		this.sheetName = sheetName;
		this.templateFileName = templateFileName;
	}

	static ImportType fromPath(String path) {
		return Arrays.stream(values())
			.filter(t -> t.path.equals(path))
			.findFirst()
			.orElseThrow(() -> Errors.validation("type", "valeurs possibles : products, customers, suppliers"));
	}

}
