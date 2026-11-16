package dz.erp.backend.payments.payment;

import java.util.List;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.SupplierDirectory;
import dz.erp.backend.printing.DocumentPrinter;
import dz.erp.backend.printing.PrintDocument;
import dz.erp.backend.printing.PrintLanguage;
import dz.erp.backend.printing.PrintReceipt;

import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PDF of a payment: « Reçu de paiement » (IN) or « Bon de décaissement » (OUT), FR / AR / bilingual, with its
 * allocations and the amount in words. A draft prints with the "BROUILLON" watermark, a cancelled payment with
 * "ANNULÉ". The partner block is the snapshot taken at validation (V17); a draft prints the CURRENT customer /
 * supplier.
 * Not {@code @Transactional}: the model is read in {@link Model}'s own read-only transaction, then the PDF is made
 * without holding a database connection.
 */
@Service
public class PaymentPrintService {

	public record Pdf(byte[] content, String fileName) {
	}

	private final Model model;

	private final DocumentPrinter printer;

	PaymentPrintService(Model model, DocumentPrinter printer) {
		this.model = model;
		this.printer = printer;
	}

	public Pdf pdf(long id, PrintLanguage language) {
		PrintReceipt receipt = model.build(id);
		String name = (receipt.draft() || receipt.number() == null ? "brouillon-" + id : receipt.number()) + ".pdf";
		return new Pdf(printer.receipt(receipt, language), name);
	}

	@Component
	@Transactional(readOnly = true)
	static class Model {

		private final PaymentReads reads;

		private final CustomerDirectory customers;

		private final SupplierDirectory suppliers;

		Model(PaymentReads reads, CustomerDirectory customers, SupplierDirectory suppliers) {
			this.reads = reads;
			this.customers = customers;
			this.suppliers = suppliers;
		}

		PrintReceipt build(long id) {
			Payment p = reads.find(id);
			PaymentDto.Detail d = reads.detail(p);
			PrintDocument.Party party;
			Payment.PartnerSnapshot snap = p.partnerSnapshot().orElse(null);
			if (snap != null) {
				party = new PrintDocument.Party(snap.name(), snap.address(), snap.wilaya(), snap.rc(), snap.nif(),
						snap.nis(), snap.ai(), null, false);
			}
			else if (p.isCustomer()) {
				CustomerDirectory.CustomerInfo c = customers.customer(p.getCustomerId()).orElseThrow();
				party = new PrintDocument.Party(c.name(), c.address(), c.wilaya(), c.rc(), c.nif(), c.nis(), c.ai(),
						c.taxRegime(), c.tvaExempt());
			}
			else {
				SupplierDirectory.SupplierInfo s = suppliers.supplier(p.getSupplierId()).orElseThrow();
				party = new PrintDocument.Party(s.name(), s.address(), s.wilaya(), s.rc(), s.nif(), s.nis(), s.ai(), null,
						false);
			}
			PrintReceipt.Instrument instrument = d.instrument() == null ? null
					: new PrintReceipt.Instrument(d.instrument().number(), d.instrument().bank(),
							d.instrument().dueDate(), d.instrument().drawerName(), d.instrument().status());
			List<PrintReceipt.Allocation> allocations = d.allocations().stream()
				.map(a -> new PrintReceipt.Allocation(PaymentTargets.OPENING_BALANCE.equals(a.targetType()), a.number(),
						a.supplierInvoiceNumber(), a.docDate(), a.amount()))
				.toList();
			String account = d.treasuryAccount() == null ? null
					: d.treasuryAccount().code() + " – " + d.treasuryAccount().name();
			return new PrintReceipt(p.isIn(), p.isDraft(), Payment.CANCELLED.equals(p.getStatus()), p.getNumber(),
					p.getPaymentDate(), p.getCurrency(), party, p.getMethod(), p.getAmount(), instrument, account,
					allocations, d.unallocated(), p.getNotes());
		}

	}

}
