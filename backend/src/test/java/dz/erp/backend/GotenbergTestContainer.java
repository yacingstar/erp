package dz.erp.backend;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * The Gotenberg container of the tests: EXACTLY the image and the options of compose.yaml (service "gotenberg"),
 * so the tests print with the same Chromium as dev / production. {@code GotenbergImageTests} fails if compose.yaml
 * and this class ever disagree.
 */
public final class GotenbergTestContainer {

	/** Same tag as compose.yaml, never "latest". */
	public static final String IMAGE = "gotenberg/gotenberg:8.40.0-chromium";

	/** Same command as compose.yaml. */
	public static final String[] COMMAND = { "gotenberg", "--chromium-disable-javascript=true",
			"--chromium-allow-list=^file:///tmp/.*" };

	private GotenbergTestContainer() {
	}

	public static GenericContainer<?> create() {
		return new GenericContainer<>(DockerImageName.parse(IMAGE))
			.withCommand(COMMAND)
			.withExposedPorts(3000)
			.waitingFor(Wait.forHttp("/health").forPort(3000).forStatusCode(200));
	}

	public static String url(GenericContainer<?> container) {
		return "http://" + container.getHost() + ":" + container.getMappedPort(3000);
	}

}
