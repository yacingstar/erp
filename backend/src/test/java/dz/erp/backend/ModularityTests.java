package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.junit.jupiter.api.Test;

import dz.erp.backend.masterdata.ProductCostPrices;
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
			.containsExactlyInAnyOrder("platform", "masterdata", "sales", "purchases", "stock", "payments", "printing",
					"reports", "shared");
		assertThat(MODULES.getModuleByName("shared")).hasValueSatisfying(m -> assertThat(m.isOpen()).isTrue());
	}

	/**
	 * The CMUP (product.cost_price) is owned by the stock module: outside master data itself, ONLY stock classes may
	 * use {@link ProductCostPrices} (its setter). Purchases go through the stock ledger.
	 */
	@Test
	void onlyTheStockModuleChangesTheCmup() {
		JavaClasses classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("dz.erp.backend");
		ArchRuleDefinition.noClasses()
			.that().resideOutsideOfPackages("dz.erp.backend.stock..", "dz.erp.backend.masterdata..")
			.should().dependOnClassesThat().belongToAnyOf(ProductCostPrices.class)
			.check(classes);
	}

}
