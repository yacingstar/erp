package dz.erp.backend.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import dz.erp.backend.sales.SalesTestBase;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.test.web.servlet.MvcResult;

/** Helpers of the report tests: dates, users limited to one depot, and reading the .xlsx answers with POI. */
abstract class ReportsTestBase extends SalesTestBase {

	/** A copy of the Excel files is written here, to look at them. */
	static final Path SAMPLES = Path.of("target", "report-samples");

	static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

	static LocalDate today() {
		return AlgeriaTime.today();
	}

	static String day(int offset) {
		return today().plusDays(offset).toString();
	}

	/** A custom role with exactly these permissions and a user with it, limited to {@code depotId} (null = all). */
	String roleUser(Shop s, String roleName, Set<String> permissions, Long depotId) {
		long tenant = s.tenant().tenantId();
		long roleId = db.sql("INSERT INTO role (tenant_id, name, is_system) VALUES (?, ?, FALSE) RETURNING id")
			.params(tenant, roleName).query(Long.class).single();
		for (String permission : permissions) {
			db.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, ?)")
				.params(tenant, roleId, permission).update();
		}
		String phone = "+213" + nextPhone().substring(1);
		long userId = db.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, password_hash)
				VALUES (?, ?, ?, (SELECT password_hash FROM app_user WHERE tenant_id = ? AND is_owner)) RETURNING id""")
			.params(tenant, roleName, phone, tenant).query(Long.class).single();
		db.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, ?, ?)")
			.params(tenant, userId, s.companyId(), depotId, roleId).update();
		return phone;
	}

	Api loginAs(Shop s, String phone) {
		return login(phone, s.tenant().password());
	}

	/** GET of an .xlsx export: 200, the Excel content type, an attachment; opened with POI. */
	XSSFWorkbook xlsx(Api api, String url, String sampleName) {
		MvcResult result = api.raw(url);
		assertThat(result.getResponse().getStatus()).as("%s: %s", url, contentOf(result)).isEqualTo(200);
		assertThat(result.getResponse().getContentType()).isEqualTo(XLSX);
		assertThat(result.getResponse().getHeader("Content-Disposition")).startsWith("attachment").contains(".xlsx");
		byte[] bytes = result.getResponse().getContentAsByteArray();
		try {
			if (sampleName != null) {
				Files.createDirectories(SAMPLES);
				Files.write(SAMPLES.resolve(sampleName), bytes);
			}
			return new XSSFWorkbook(new ByteArrayInputStream(bytes));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static String contentOf(MvcResult result) {
		try {
			return result.getResponse().getContentAsString();
		}
		catch (Exception ex) {
			return "?";
		}
	}

	/** The index of the first row whose first cell is {@code firstHeader}. */
	static int headerRow(Sheet sheet, String firstHeader) {
		for (Row row : sheet) {
			if (row.getCell(0) != null && firstHeader.equals(text(row.getCell(0)))) {
				return row.getRowNum();
			}
		}
		throw new AssertionError("no header row starting with " + firstHeader);
	}

	static List<String> texts(Row row) {
		List<String> out = new ArrayList<>();
		for (int i = 0; i < row.getLastCellNum(); i++) {
			out.add(text(row.getCell(i)));
		}
		return out;
	}

	static String text(Cell cell) {
		if (cell == null) {
			return "";
		}
		return cell.getCellType() == CellType.NUMERIC ? String.valueOf(cell.getNumericCellValue()) : cell.getStringCellValue();
	}

	/** The number in the column whose header is {@code header}, on {@code row}. */
	static double number(Sheet sheet, int headerRow, Row row, String header) {
		int col = texts(sheet.getRow(headerRow)).indexOf(header);
		assertThat(col).as("column %s", header).isNotNegative();
		Cell cell = row.getCell(col);
		assertThat(cell).as("cell %s on row %d", header, row.getRowNum()).isNotNull();
		return cell.getNumericCellValue();
	}

	static String cellText(Sheet sheet, int headerRow, Row row, String header) {
		int col = texts(sheet.getRow(headerRow)).indexOf(header);
		assertThat(col).as("column %s", header).isNotNegative();
		return text(row.getCell(col));
	}

}
