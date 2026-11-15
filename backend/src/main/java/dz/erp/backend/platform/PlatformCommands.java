package dz.erp.backend.platform;

import java.util.Arrays;
import java.util.Set;

import dz.erp.backend.platform.onboarding.OnboardingCli;
import dz.erp.backend.platform.onboarding.TenantAdminCli;

/**
 * Public entry point of the platform command-line tools, used only by {@code BackendApplication.main}:
 * <pre>
 * java -jar backend.jar onboard-tenant ...   create a tenant (OnboardingCli)
 * java -jar backend.jar update-tenant ...    change its subscription, status, plan, limits (TenantAdminCli)
 * java -jar backend.jar list-tenants         every tenant with its usage (TenantAdminCli)
 * </pre>
 * The tools themselves are internal to the platform module. None of them starts Spring (no web server).
 */
public final class PlatformCommands {

	private static final Set<String> NAMES = Set.of(OnboardingCli.COMMAND, TenantAdminCli.UPDATE_COMMAND,
			TenantAdminCli.LIST_COMMAND);

	private PlatformCommands() {
	}

	/** True if the program arguments ask for one of the tools ({@code args[0]} = its name). */
	public static boolean isRequested(String[] args) {
		return args.length > 0 && NAMES.contains(args[0]);
	}

	/** Runs the tool named by {@code args[0]} with the arguments after it, then exits the JVM. */
	public static void run(String[] args) {
		String[] options = Arrays.copyOfRange(args, 1, args.length);
		if (OnboardingCli.COMMAND.equals(args[0])) {
			OnboardingCli.main(options);
		}
		else {
			TenantAdminCli.main(args[0], options);
		}
	}

}
