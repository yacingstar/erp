package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * deploy/compose.prod.yaml (report 25) keeps its promises. No Docker: the file is read as text (the tests run in
 * backend/).
 */
public class ProductionComposeTests {

	private static String compose() throws IOException {
		return Files.readString(Path.of("..", "deploy", "compose.prod.yaml"), StandardCharsets.UTF_8);
	}

	/** The text of one service, from "  name:" to the next service / top-level key. */
	private static String service(String compose, String name) {
		Matcher m = Pattern.compile("(?ms)^  " + name + ":\\n(.*?)(?=^  [a-z]+:\\n|^\\S)").matcher(compose);
		assertThat(m.find()).as("service %s", name).isTrue();
		return m.group(1);
	}

	/** The image of the "postgres" service: NonSuperuserOwnerProductionTests starts exactly this one. */
	public static String postgresImage() throws IOException {
		Matcher m = Pattern.compile("(?m)^    image: (\\S+)").matcher(service(compose(), "postgres"));
		assertThat(m.find()).as("image of the postgres service").isTrue();
		return m.group(1);
	}

	@Test
	void exactImageTagsAndThePostgresOfTheNonSuperuserTest() throws IOException {
		String compose = compose();
		assertThat(postgresImage()).startsWith("postgres:");              // its exact tag: checked in the loop below
		for (Matcher m = Pattern.compile("image: (\\S+)").matcher(compose); m.find();) {
			String image = m.group(1);
			if (!image.startsWith("erp-")) {                       // our own images are tagged with the git commit
				assertThat(image).as("exact version").matches(".*:\\d+\\.\\d+(\\.\\d+)?(-[a-z0-9.]+)?");
			}
		}
	}

	@Test
	void onlyCaddyIsPublishedAndTheInternalNetworkHasNoInternet() throws IOException {
		String compose = compose();
		for (String name : new String[] { "postgres", "gotenberg", "backend" }) {
			assertThat(service(compose, name)).as(name).doesNotContainPattern("(?m)^    ports:");
			assertThat(service(compose, name)).as(name).contains("networks: [internal]");
		}
		assertThat(service(compose, "caddy")).contains("\"80:80\"").contains("\"443:443\"");
		assertThat(compose).containsPattern("(?ms)^  internal:\\n    internal: true");
		// the trusted proxy of the backend = caddy's fixed address
		Matcher ip = Pattern.compile("ipv4_address: (\\S+)").matcher(service(compose, "caddy"));
		assertThat(ip.find()).isTrue();
		assertThat(service(compose, "backend"))
			.contains("ERP_TRUSTED_PROXY_REGEX: '" + ip.group(1).replace(".", "\\.") + "'")
			.contains("SPRING_PROFILES_ACTIVE: prod");
	}

	@Test
	void logRotationTimezoneAndRestartForEveryRunningService() throws IOException {
		String compose = compose();
		assertThat(compose).contains("max-size: \"10m\"").contains("max-file: \"5\"");
		for (String name : new String[] { "postgres", "gotenberg", "backend", "caddy" }) {
			assertThat(service(compose, name)).as(name).contains("restart: unless-stopped")
				.contains("logging: *logging").contains("TZ: Africa/Algiers");
		}
	}

}
