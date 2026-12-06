package dz.erp.backend.masterdata.importer;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs an import, ALL OR NOTHING:
 * <ol>
 *   <li>the file is read and checked (format, size, rows, columns) before touching the database;</li>
 *   <li>ONE transaction then checks every row against the database and, for a commit without any error, writes
 *       all of them;</li>
 *   <li>preview, or any error: the transaction is rolled back, nothing is written (not even a new family). A commit
 *       with errors is refused with 400 IMPORT_HAS_ERRORS (+ the report); an unexpected database error in the
 *       middle also rolls everything back.</li>
 * </ol>
 */
@Service
public class ImportService {

	enum Mode {
		PREVIEW, COMMIT
	}

	enum OnExisting {
		ERROR, UPDATE
	}

	private final TransactionTemplate tx;

	private final ProductImporter products;

	private final CustomerImporter customers;

	private final SupplierImporter suppliers;

	private final AuditTrail audit;

	ImportService(PlatformTransactionManager transactionManager, ProductImporter products, CustomerImporter customers,
			SupplierImporter suppliers, AuditTrail audit) {
		this.audit = audit;
		this.tx = new TransactionTemplate(transactionManager);
		this.products = products;
		this.customers = customers;
		this.suppliers = suppliers;
	}

	ImportReport run(ImportType type, Mode mode, OnExisting onExisting, String fileName, byte[] content) {
		ImportTable table = ImportFiles.read(fileName, content);
		boolean commit = mode == Mode.COMMIT;
		boolean update = onExisting == OnExisting.UPDATE;

		ImportReport report = tx.execute(status -> {
			ImportOutcome outcome = switch (type) {
				case PRODUCTS -> products.run(table, update, commit);
				case CUSTOMERS -> customers.run(table, update, commit);
				case SUPPLIERS -> suppliers.run(table, update, commit);
			};
			boolean written = commit && !outcome.checker().hasErrors();
			if (!written) {
				status.setRollbackOnly();                 // preview or errors: leave the database untouched
			}
			else {
				// one audit row per committed import (in the same transaction): what, how many, which file
				audit.record("import", CompanyScope.current().companyId(), "IMPORT_" + type.name(), null,
						AuditTrail.values("type", type.path, "fileName", fileName, "onExisting",
								onExisting.name().toLowerCase(Locale.ROOT), "totalRows", outcome.totalRows(), "created",
								outcome.toCreate(), "updated", outcome.toUpdate(), "newFamilies",
								outcome.newFamilies().size()));
			}
			return report(type, mode, onExisting, outcome, written);
		});
		if (commit) {
			// after the transaction: committed, or refused with errors (then nothing was written)
			BusinessLog.log("import_finished", "kind", type.path, "committed", report.committed(), "created",
					report.committed() ? report.toCreate() : 0, "updated", report.committed() ? report.toUpdate() : 0,
					"rejected", report.rowsWithErrors());
		}
		if (commit && !report.committed()) {
			throw Errors.badRequest("IMPORT_HAS_ERRORS",
					"Le fichier contient des erreurs : rien n'a été importé. Corrigez-les puis réessayez.",
					Map.of("report", report));
		}
		return report;
	}

	private static ImportReport report(ImportType type, Mode mode, OnExisting onExisting, ImportOutcome outcome,
			boolean committed) {
		List<ImportReport.RowError> errors = outcome.checker().errors();
		List<ImportReport.RowError> listed = errors.size() > ImportReport.MAX_LISTED_ERRORS
				? List.copyOf(errors.subList(0, ImportReport.MAX_LISTED_ERRORS)) : List.copyOf(errors);
		return new ImportReport(type.path, mode.name().toLowerCase(Locale.ROOT), onExisting.name().toLowerCase(Locale.ROOT),
				outcome.totalRows(), outcome.toCreate(), outcome.toUpdate(), outcome.checker().rowsWithErrors(),
				errors.size(), listed, errors.size() > listed.size(), outcome.newFamilies(), committed);
	}

	static Mode mode(String value) {
		try {
			return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw Errors.validation("mode", "valeurs possibles : preview, commit");
		}
	}

	static OnExisting onExisting(String value) {
		try {
			return OnExisting.valueOf(value.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw Errors.validation("onExisting", "valeurs possibles : error, update");
		}
	}

}
