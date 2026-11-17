package dz.erp.backend.shared.config;

import dz.erp.backend.shared.config.ProductionSettingsCheck.ProductionSettingsException;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Turns {@link ProductionSettingsException} into Spring Boot's short "APPLICATION FAILED TO START" report (one line
 * per missing / unsafe variable, then what to do) instead of a long stack trace. Registered in
 * META-INF/spring.factories.
 */
public class ProductionSettingsFailureAnalyzer extends AbstractFailureAnalyzer<ProductionSettingsException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, ProductionSettingsException cause) {
		StringBuilder description = new StringBuilder("The \"prod\" profile is active, but these settings are wrong:");
		cause.problems().forEach(problem -> description.append(System.lineSeparator()).append("  - ").append(problem));
		return new FailureAnalysis(description.toString(),
				"Fill every variable in deploy/.env (documented in deploy/.env.example), then: "
						+ "docker compose -f compose.prod.yaml up -d. See DEPLOY.md step 4.",
				cause);
	}

}
