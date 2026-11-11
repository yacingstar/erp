package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Checks the module structure (no Spring context, no database): modules may only use each other's public API,
 * and there must be no dependency cycle between modules. Fails the build if a module reaches into another
 * module's internal classes.
 */
class ModularityTests {

	private static final ApplicationModules MODULES = ApplicationModules.of(BackendApplication.class);

	@Test
	void moduleBoundariesAreRespected() {
		MODULES.verify();
	}

	@Test
	void allModulesAreDetected() {
		assertThat(MODULES.stream().map(ApplicationModule::getIdentifier).map(Object::toString))
			.containsExactlyInAnyOrder("platform", "masterdata", "sales", "purchases", "stock", "payments", "shared");
		assertThat(MODULES.getModuleByName("shared")).hasValueSatisfying(m -> assertThat(m.isOpen()).isTrue());
	}

}
