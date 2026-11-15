package dz.erp.backend;

import dz.erp.backend.platform.PlatformCommands;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Modular monolith: every direct sub-package (platform, masterdata, sales, purchases, stock, payments, printing,
 * shared) is a Spring Modulith application module. "shared" is the shared kernel, always loaded in module tests.
 * <p>
 * {@code java -jar backend.jar} starts the web application;
 * {@code java -jar backend.jar onboard-tenant | update-tenant | list-tenants ...} runs a platform command-line tool
 * instead (no Spring context, no web server), see {@link PlatformCommands}.
 */
@SpringBootApplication
@Modulithic(sharedModules = "shared")
public class BackendApplication {

	public static void main(String[] args) {
		if (PlatformCommands.isRequested(args)) {
			PlatformCommands.run(args);
			return;
		}
		SpringApplication.run(BackendApplication.class, args);
	}

}
