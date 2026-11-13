package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import dz.erp.backend.platform.Permission;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every master-data and settings endpoint is protected by {@code @PreAuthorize("hasAuthority('<code>')")}, and every
 * code used there really exists in {@link Permission} (a typo would lock everybody out, silently).
 */
class EndpointPermissionTests extends IntegrationTestBase {

	private static final Pattern CODE = Pattern.compile("hasAuthority\\('([^']+)'\\)");

	@Autowired
	private RequestMappingHandlerMapping mappings;

	@Test
	void everyMasterDataAndSettingsEndpointNeedsARealPermission() {
		List<String> checked = new ArrayList<>();
		mappings.getHandlerMethods().forEach((info, method) -> {
			String paths = info.getPatternValues().toString();
			if (!paths.contains("/api/masterdata") && !paths.contains("/api/settings")) {
				return;
			}
			PreAuthorize rule = preAuthorize(method);
			assertThat(rule).as("no @PreAuthorize on %s", paths).isNotNull();
			Matcher matcher = CODE.matcher(rule.value());
			assertThat(matcher.find()).as("expression of %s: %s", paths, rule.value()).isTrue();
			assertThat(Permission.fromCode(matcher.group(1))).as("unknown permission code in %s", paths).isPresent();
			checked.add(paths);
		});
		assertThat(checked).as("endpoints checked").hasSizeGreaterThan(50);
	}

	private static PreAuthorize preAuthorize(HandlerMethod method) {
		PreAuthorize onMethod = method.getMethodAnnotation(PreAuthorize.class);
		return onMethod != null ? onMethod : method.getBeanType().getAnnotation(PreAuthorize.class);
	}

}
