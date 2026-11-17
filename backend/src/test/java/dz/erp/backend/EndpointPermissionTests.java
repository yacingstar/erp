package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import dz.erp.backend.platform.Permission;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every master-data, settings, stock, purchases, sales, payments and treasury endpoint is protected by
 * {@code @PreAuthorize("hasAuthority('<code>')")} (possibly several, joined by and / or), and every code used there
 * really exists in {@link Permission} (a typo would lock everybody out, silently).
 */
class EndpointPermissionTests extends IntegrationTestBase {

	private static final Pattern CODE = Pattern.compile("hasAuthority\\('([^']+)'\\)");

	/** The application's own mapping (Actuator, report 25, adds a second RequestMappingHandlerMapping bean). */
	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping mappings;

	@Test
	void everyBusinessEndpointNeedsARealPermission() {
		List<String> checked = new ArrayList<>();
		mappings.getHandlerMethods().forEach((info, method) -> {
			String paths = info.getPatternValues().toString();
			if (!paths.contains("/api/masterdata") && !paths.contains("/api/settings") && !paths.contains("/api/stock")
					&& !paths.contains("/api/purchases") && !paths.contains("/api/sales")
					&& !paths.contains("/api/payments") && !paths.contains("/api/treasury")
					&& !paths.contains("/api/reports")) {
				return;
			}
			PreAuthorize rule = preAuthorize(method);
			assertThat(rule).as("no @PreAuthorize on %s", paths).isNotNull();
			Matcher matcher = CODE.matcher(rule.value());
			int codes = 0;
			while (matcher.find()) {
				assertThat(Permission.fromCode(matcher.group(1))).as("unknown permission code in %s", paths).isPresent();
				codes++;
			}
			assertThat(codes).as("expression of %s: %s", paths, rule.value()).isPositive();
			checked.add(paths);
		});
		assertThat(checked).as("endpoints checked").hasSizeGreaterThan(120);
		assertThat(checked).anyMatch(p -> p.contains("/api/purchases/documents/{id}/validate"))
			.anyMatch(p -> p.contains("/api/stock/transfers/{id}/cancel"))
			.anyMatch(p -> p.contains("/api/sales/documents/{id}/validate"))
			.anyMatch(p -> p.contains("/api/sales/counter"))
			.anyMatch(p -> p.contains("/api/payments/payments/{id}/validate"))
			.anyMatch(p -> p.contains("/api/payments/instruments/deposit"))
			.anyMatch(p -> p.contains("/api/payments/aging/customers"))
			.anyMatch(p -> p.contains("/api/treasury/cash-sessions/{id}/close"))
			.anyMatch(p -> p.contains("/api/reports/margins.xlsx"))
			.anyMatch(p -> p.contains("/api/reports/accounting/vat"));
	}

	private static PreAuthorize preAuthorize(HandlerMethod method) {
		PreAuthorize onMethod = method.getMethodAnnotation(PreAuthorize.class);
		return onMethod != null ? onMethod : method.getBeanType().getAnnotation(PreAuthorize.class);
	}

}
