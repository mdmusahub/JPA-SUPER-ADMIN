package io.github.mdmusahub.jpaadmin.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.mdmusahub.jpaadmin.storage.StorageProvider;
import io.github.mdmusahub.jpaadmin.storage.StoredFile;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"jpa.admin.path=/ops", "spring.jpa.open-in-view=false"})
@AutoConfigureMockMvc
@Import(UploadCleanupPagesTest.Time.class)
@DirtiesContext
class UploadCleanupPagesTest {
    private static final String PAGE = "/ops/uploads/cleanup";
    private static final String PREVIEW = PAGE + "/preview";
    private static final String CONFIRM = PAGE + "/confirm";
    @TempDir static Path root;
    @Autowired private MockMvc mvc;
    @Autowired private StorageProvider provider;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        registry.add("jpa.admin.storage.default.directory", () -> root.toString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Time {
        @Bean
        @Primary
        Clock maintenanceClock() {
            return Clock.offset(Clock.systemUTC(), Duration.ofDays(2));
        }
    }

    private static String result(MockBrowser browser) {
        return await().atMost(Duration.ofSeconds(20)).until(
                () -> browser.get(PAGE).getContentAsString(), html -> !html.contains("Refresh status"));
    }

    @Test
    void authenticatedNoScriptPreviewAndExplicitConfirmationOnACustomPath() throws Exception {
        assertThat(Path.of(provider.location("default"))).isEqualTo(root.toAbsolutePath());
        StoredFile file = provider.store("default", "categories", "png", new ByteArrayInputStream(new byte[]{1}), 20);
        Path path = root.resolve(file.key());
        MockBrowser browser = MockBrowser.signedIn(mvc, "/ops");
        assertThat(browser.get("/ops").getContentAsString()).contains("href=\"" + PAGE + "\"");
        String ready = browser.get(PAGE).getContentAsString();
        assertThat(ready).contains(PREVIEW).doesNotContain(CONFIRM, "maintenance window");
        assertThat(browser.post(PREVIEW).getStatus()).isEqualTo(403);
        assertThat(browser.post(PREVIEW, "_csrf", MockBrowser.csrf(ready)).getStatus()).isEqualTo(303);
        String review = result(browser);
        assertThat(review).contains(file.key(), "maintenance window", CONFIRM).doesNotContain(root.toString());
        assertThat(path).exists();
        Matcher token = Pattern.compile("name=\"confirmationToken\" value=\"([a-f0-9]{64})\"").matcher(review);
        assertThat(token.find()).isTrue();
        String csrf = MockBrowser.csrf(review);
        assertThat(browser.post(CONFIRM, "acknowledge", "yes", "confirmationToken", token.group(1)).getStatus()).isEqualTo(403);
        assertThat(browser.post(CONFIRM, "_csrf", csrf, "confirmationToken", token.group(1)).getStatus()).isEqualTo(400);
        assertThat(browser.post(CONFIRM, "_csrf", csrf, "acknowledge", "yes").getStatus()).isEqualTo(400);
        assertThat(browser.post(CONFIRM, "_csrf", csrf, "acknowledge", "yes", "confirmationToken", token.group(1),
                "confirmationToken", token.group(1)).getStatus()).isEqualTo(400);
        MockBrowser other = MockBrowser.signedIn(mvc, "/ops");
        String different = MockBrowser.csrf(other.get(PAGE).getContentAsString());
        assertThat(other.post(CONFIRM, "_csrf", different, "acknowledge", "yes",
                "confirmationToken", token.group(1)).getStatus()).isEqualTo(400);
        assertThat(path).exists();
        assertThat(browser.post(CONFIRM, "_csrf", csrf, "acknowledge", "yes",
                "confirmationToken", token.group(1)).getStatus()).isEqualTo(303);
        assertThat(result(browser)).contains("1 deleted", "0 failed").doesNotContain("confirmationToken");
        assertThat(path).doesNotExist();
        assertThat(browser.post(CONFIRM, "_csrf", csrf, "acknowledge", "yes",
                "confirmationToken", token.group(1)).getStatus()).isEqualTo(400);
    }

    @Test
    void aHostAccountWithoutTheConsoleAuthorityCannotAccessMaintenance() throws Exception {
        assertThat(mvc.perform(get(PAGE).with(user("visitor").roles("USER"))).andReturn().getResponse().getStatus())
                .isIn(302, 303, 401, 403);
        for (String route : new String[]{PREVIEW, CONFIRM}) {
            assertThat(mvc.perform(post(route).with(user("visitor").roles("USER")).with(csrf()))
                    .andReturn().getResponse().getStatus()).isIn(302, 303, 401, 403);
        }
    }

    @Test
    void anonymousVisitorsCannotScanOrDeleteEvenWithCsrf() throws Exception {
        MockBrowser anonymous = new MockBrowser(mvc);
        String csrf = MockBrowser.csrf(anonymous.get("/ops/login").getContentAsString());
        assertThat(anonymous.get(PAGE).getStatus()).isIn(302, 303, 401, 403);
        for (String route : new String[]{PREVIEW, CONFIRM}) {
            assertThat(anonymous.post(route, "_csrf", csrf, "acknowledge", "yes").getStatus()).isIn(302, 303, 401, 403);
        }
    }
}
