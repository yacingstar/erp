package dz.erp.backend.platform.settings;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CURRENT company's logo (printed on the documents), stored in company.logo (BYTEA, V14):
 * <ul>
 *   <li>PNG or JPEG only, recognized by the file's first bytes (the file name and the browser's content type are not
 *       trusted): otherwise 400 UNSUPPORTED_FORMAT;</li>
 *   <li>at most {@value #MAX_BYTES} bytes (500 KB): otherwise 413 FILE_TOO_LARGE; an empty file: 400 EMPTY_FILE.</li>
 * </ul>
 * JdbcClient on purpose: the {@link Company} entity never loads the bytes (the settings screen doesn't need them).
 */
@Service
@Transactional
class CompanyLogoService {

	static final int MAX_BYTES = 500 * 1024;

	static final String PNG = "image/png";

	static final String JPEG = "image/jpeg";

	record Logo(byte[] content, String contentType) {
	}

	private final JdbcClient jdbc;

	CompanyLogoService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** @return the stored logo's content type and size */
	Map<String, Object> upload(byte[] content) {
		if (content.length == 0) {
			throw Errors.badRequest("EMPTY_FILE", "Le fichier est vide.", Map.of());
		}
		if (content.length > MAX_BYTES) {
			throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE",
					"Logo trop volumineux (500 Ko maximum).", Map.of("maxBytes", MAX_BYTES));
		}
		String type = detect(content).orElseThrow(() -> Errors.badRequest("UNSUPPORTED_FORMAT",
				"Format non pris en charge : utilisez une image PNG ou JPEG.", Map.of("allowed", List.of("png", "jpeg"))));
		jdbc.sql("""
				UPDATE company SET logo = ?, logo_content_type = ?, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(content, type, currentUserId(), CompanyScope.current().companyId())
			.update();
		return Map.of("contentType", type, "size", content.length);
	}

	@Transactional(readOnly = true)
	Optional<Logo> get() {
		return jdbc.sql("SELECT logo, logo_content_type FROM company WHERE id = ? AND logo IS NOT NULL")
			.param(CompanyScope.current().companyId())
			.query((rs, i) -> new Logo(rs.getBytes("logo"), rs.getString("logo_content_type")))
			.optional();
	}

	void delete() {
		jdbc.sql("""
				UPDATE company SET logo = NULL, logo_content_type = NULL, updated_at = now(), updated_by = ?
				 WHERE id = ?""")
			.params(currentUserId(), CompanyScope.current().companyId())
			.update();
	}

	/** PNG starts with 89 50 4E 47 0D 0A 1A 0A, JPEG with FF D8 FF. */
	static Optional<String> detect(byte[] c) {
		if (c.length >= 8 && (c[0] & 0xFF) == 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G' && c[4] == 0x0D
				&& c[5] == 0x0A && c[6] == 0x1A && c[7] == 0x0A) {
			return Optional.of(PNG);
		}
		if (c.length >= 3 && (c[0] & 0xFF) == 0xFF && (c[1] & 0xFF) == 0xD8 && (c[2] & 0xFF) == 0xFF) {
			return Optional.of(JPEG);
		}
		return Optional.empty();
	}

	private static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}

}
