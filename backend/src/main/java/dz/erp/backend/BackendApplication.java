package dz.erp.backend;

import java.util.Arrays;

import dz.erp.backend.platform.OnboardingCommand;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Modular monolith: every direct sub-package (platform, masterdata, sales, purchases, stock, payments, printing,
 * shared) is a Spring Modulith application module. "shared" is the shared kernel, always loaded in module tests.
 * <p>
 * {@code java -jar backend.jar} starts the web application;
 * {@code java -jar backend.jar onboard-tenant ...} runs the onboarding command-line tool instead (no Spring
 * context, no web server), see {@link OnboardingCommand}.
 */
@SpringBootApplication
@Modulithic(sharedModules = "shared")
public class BackendApplication {

	public static void main(String[] args) {
		if (OnboardingCommand.isRequested(args)) {
			OnboardingCommand.run(Arrays.copyOfRange(args, 1, args.length));
			return;
		}
		SpringApplication.run(BackendApplication.class, args);
	}

}
