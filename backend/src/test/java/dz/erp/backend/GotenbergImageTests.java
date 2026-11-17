package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * compose.yaml (dev / production) and the tests use the SAME Gotenberg image, with an exact version tag, and the
 * same hardening options. No Spring, no Docker: reads ../compose.yaml (the tests run in backend/).
 */
class GotenbergImageTests {

	@Test
	void composeAndTestsUseTheSameExactGotenbergImage() throws IOException {
		String compose = Files.readString(Path.of("..", "compose.yaml"), StandardCharsets.UTF_8);
		assertThat(compose).contains("image: " + GotenbergTestContainer.IMAGE);
		assertThat(GotenbergTestContainer.IMAGE).matches("gotenberg/gotenberg:8\\.\\d+\\.\\d+(-chromium)?")
			.doesNotContain("latest");
		for (String option : GotenbergTestContainer.COMMAND) {
			assertThat(compose).as("compose.yaml command").contains("\"" + option + "\"");
		}
		// only reachable from this machine in dev, never published on the network
		assertThat(compose).contains("\"127.0.0.1:3000:3000\"");

		// production (report 25): the same image and the same options (and no port: ProductionComposeTests)
		String prod = Files.readString(Path.of("..", "deploy", "compose.prod.yaml"), StandardCharsets.UTF_8);
		assertThat(prod).contains("image: " + GotenbergTestContainer.IMAGE);
		for (String option : GotenbergTestContainer.COMMAND) {
			assertThat(prod).as("compose.prod.yaml command").contains("\"" + option + "\"");
		}
	}

}
