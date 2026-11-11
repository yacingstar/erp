package dz.erp.backend.platform;

import dz.erp.backend.platform.onboarding.OnboardingCli;

/**
 * Public entry point of the onboarding command-line tool, used only by {@code BackendApplication.main}
 * ({@code java -jar backend.jar onboard-tenant ...}). The tool itself is internal to the platform module.
 */
public final class OnboardingCommand {

	public static final String NAME = OnboardingCli.COMMAND;

	private OnboardingCommand() {
	}

	/** True if the program arguments ask for this tool ({@code args[0] = "onboard-tenant"}). */
	public static boolean isRequested(String[] args) {
		return args.length > 0 && NAME.equals(args[0]);
	}

	/** Runs the tool with the arguments AFTER the command name, then exits the JVM. */
	public static void run(String[] options) {
		OnboardingCli.main(options);
	}

}
