package dz.erp.backend.masterdata.importer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelService;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The .xlsx templates: one header row (French, required columns end with " *", in bold), one example row.
 * Code and barcode columns are formatted as TEXT, so Excel keeps leading zeros and does not turn a barcode into
 * 6,13E+12. The product template has one "Prix &lt;level&gt;" column per active price level of the company.
 */
@Component
class ImportTemplates {

	/** A column of the template and the value of the example row (String = text cell, Number = number cell). */
	private record Column(String header, Object example, boolean text) {
	}

	private final PriceLevelService priceLevels;

	ImportTemplates(PriceLevelService priceLevels) {
		this.priceLevels = priceLevels;
	}

	@Transactional(readOnly = true)
	byte[] template(ImportType type) {
		List<Column> columns = switch (type) {
			case PRODUCTS -> productColumns();
			case CUSTOMERS -> partnerColumns(CustomerImporter.COLUMNS);
			case SUPPLIERS -> partnerColumns(SupplierImporter.COLUMNS);
		};
		return write(type.sheetName, columns);
	}

	private List<Column> productColumns() {
		Map<String, Columns.Spec> spec = new java.util.HashMap<>();
		ProductImporter.FIXED_COLUMNS.forEach(s -> spec.put(s.key(), s));
		List<Column> columns = new ArrayList<>();
		columns.add(new Column(spec.get("code").templateHeader(), "P001", true));
		columns.add(new Column(spec.get("barcode").templateHeader(), "6130000000017", true));
		columns.add(new Column(spec.get("nameFr").templateHeader(), "Eau minérale 1,5 L", true));
		columns.add(new Column(spec.get("nameAr").templateHeader(), "مياه معدنية 1.5 لتر", true));
		columns.add(new Column(spec.get("family").templateHeader(), "Boissons", true));
		columns.add(new Column(spec.get("unit").templateHeader(), "PCS", true));
		columns.add(new Column(spec.get("tva").templateHeader(), "TVA19", true));
		columns.add(new Column(spec.get("minStock").templateHeader(), 24, false));
		int example = 40;
		for (PriceLevel level : priceLevels.activeLevels()) {
			columns.add(new Column(ProductImporter.PRICE_PREFIX + level.getName(), example, false));
			example += 5;
		}
		columns.add(new Column(spec.get("packName").templateHeader(), "Pack de 6", true));
		columns.add(new Column(spec.get("packQty").templateHeader(), 6, false));
		columns.add(new Column(spec.get("packBarcode").templateHeader(), "6130000000024", true));
		return columns;
	}

	private static List<Column> partnerColumns(List<Columns.Spec> specs) {
		Map<String, Object> examples = Map.ofEntries(Map.entry("code", "C001"), Map.entry("name", "Supérette El Amel"),
				Map.entry("contactName", "Karim B."), Map.entry("address", "12 rue des Frères Bouadou"),
				Map.entry("wilaya", "Alger"), Map.entry("commune", "Bir Mourad Raïs"),
				Map.entry("phone", "0550 12 34 56"), Map.entry("phone2", ""), Map.entry("email", "contact@example.dz"),
				Map.entry("rc", "16/00-1234567B21"), Map.entry("nif", "001616123456789"),
				Map.entry("nis", "001616123456789"), Map.entry("ai", "16123456789"), Map.entry("taxRegime", "NORMAL"),
				Map.entry("tvaExempt", "non"), Map.entry("priceLevel", "Gros"), Map.entry("creditLimit", 200000),
				Map.entry("paymentTermsDays", 30), Map.entry("notes", ""), Map.entry("openingBalance", 15000),
				Map.entry("openingBalanceDate", "31/12/2025"));
		return specs.stream()
			.map(s -> new Column(s.templateHeader(), examples.getOrDefault(s.key(), ""),
					!(examples.get(s.key()) instanceof Number)))
			.toList();
	}

	private static byte[] write(String sheetName, List<Column> columns) {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet(sheetName);
			Font bold = workbook.createFont();
			bold.setBold(true);
			CellStyle header = workbook.createCellStyle();
			header.setFont(bold);
			CellStyle text = workbook.createCellStyle();
			text.setDataFormat(workbook.createDataFormat().getFormat("@"));   // "@" = Excel's Text format

			Row headerRow = sheet.createRow(0);
			Row exampleRow = sheet.createRow(1);
			for (int i = 0; i < columns.size(); i++) {
				Column column = columns.get(i);
				var headerCell = headerRow.createCell(i);
				headerCell.setCellValue(column.header());
				headerCell.setCellStyle(header);
				var exampleCell = exampleRow.createCell(i);
				if (column.example() instanceof Number number) {
					exampleCell.setCellValue(number.doubleValue());
				}
				else {
					exampleCell.setCellValue(String.valueOf(column.example()));
				}
				if (column.text()) {
					sheet.setDefaultColumnStyle(i, text);
					exampleCell.setCellStyle(text);
				}
				sheet.setColumnWidth(i, Math.max(12, column.header().length() + 4) * 256);
			}
			sheet.createFreezePane(0, 1);                                   // header stays visible
			workbook.write(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
