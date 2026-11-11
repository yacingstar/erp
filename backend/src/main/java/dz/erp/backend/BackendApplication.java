package dz.erp.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Modular monolith: every direct sub-package (platform, masterdata, sales, purchases, stock, payments, shared)
 * is a Spring Modulith application module. "shared" is the shared kernel, always loaded in module tests.
 */
@SpringBootApplication
@Modulithic(sharedModules = "shared")
public class BackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(BackendApplication.class, args);
	}

}
