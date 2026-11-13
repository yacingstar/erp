package dz.erp.backend.shared.persistence;

import java.util.Locale;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import org.springframework.data.jpa.domain.Specification;

/**
 * Small building blocks for list queries (Spring Data JPA specifications = pieces of WHERE clause that can be
 * combined with {@code and} / {@code or}).
 */
public final class Specs {

	private Specs() {
	}

	/** {@code company_id = :companyId}: the first piece of EVERY list query. */
	public static <T extends CompanyScopedEntity> Specification<T> inCompany(long companyId) {
		return (root, query, cb) -> cb.equal(root.get("companyId"), companyId);
	}

	/** {@code active} filter (nothing for {@link ArchiveFilter#ALL}). */
	public static <T extends ArchivableEntity> Specification<T> archive(ArchiveFilter filter) {
		return switch (filter) {
			case ACTIVE -> (root, query, cb) -> cb.isTrue(root.get("active"));
			case ARCHIVED -> (root, query, cb) -> cb.isFalse(root.get("active"));
			case ALL -> Specification.unrestricted();
		};
	}

	/** {@code lower(expression) LIKE '%text%'}, with % and _ of the user's text escaped (they are not wildcards). */
	public static Predicate containsIgnoreCase(CriteriaBuilder cb, Expression<String> expression, String text) {
		return cb.like(cb.lower(expression), likePattern(text), '\\');
	}

	/** "50%_off" → "%50\%\_off%" (lower case). */
	public static String likePattern(String text) {
		String escaped = text.toLowerCase(Locale.ROOT)
			.replace("\\", "\\\\")
			.replace("%", "\\%")
			.replace("_", "\\_");
		return "%" + escaped + "%";
	}

	/**
	 * The same search in Java, for the small tables filtered in memory: true when {@code q} is null, or when one of
	 * the values contains it (ignoring case).
	 */
	public static boolean matches(String q, String... values) {
		if (q == null) {
			return true;
		}
		String needle = q.toLowerCase(Locale.ROOT);
		for (String value : values) {
			if (value != null && value.toLowerCase(Locale.ROOT).contains(needle)) {
				return true;
			}
		}
		return false;
	}

}
