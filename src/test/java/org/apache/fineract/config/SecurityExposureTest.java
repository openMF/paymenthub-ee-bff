package org.apache.fineract.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.fineract.api.UtilityApi;
import org.apache.fineract.service.UtilityService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** PHEE-513: endpoints that were reachable without authentication, or that took a private key. */
class SecurityExposureTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withBean(UtilityService.class,
            () -> org.mockito.Mockito.mock(UtilityService.class)).withUserConfiguration(UtilityApi.class);

    @Test
    void xSignatureIsOffUnlessADeploymentTurnsItOn() {
        runner.run(context -> assertThat(context).doesNotHaveBean(UtilityApi.class));
        runner.withPropertyValues("utility.x-signature.enabled=true").run(context -> assertThat(context).hasSingleBean(UtilityApi.class));
    }

    @Test
    void theErrorCodeApiIsNoLongerOutsideTheSecurityChain() throws Exception {
        String config = Files.readString(Path.of("src/main/java/org/apache/fineract/config/WebSecurityConfiguration.java"));
        String ignoring = config.substring(config.indexOf("web.ignoring()"), config.indexOf(");", config.indexOf("web.ignoring()")));

        assertThat(ignoring).doesNotContain("/api/v1/");
    }
}
