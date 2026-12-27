package guru.springframework.spring6reactivemongo;

import guru.springframework.spring6reactivemongo.test.config.MongoExtension;
import guru.springframework.spring6reactivemongo.web.fn.AuthTokenUtil;
import guru.springframework.spring6reactivemongo.web.rest.BeerController;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.ComposeContainer;
import org.testcontainers.containers.ContainerState;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@AutoConfigureWebTestClient
@Slf4j
@ExtendWith(MongoExtension.class)
class Spring6ReactiveMongoApplicationComposeIT {

    private static final int MONGODB_HOST_PORT = TestSocketUtils.findAvailableTcpPort();

    private static final int AUTH_SERVER_HOST_PORT = findDistinctPort(MONGODB_HOST_PORT);

    private static final ComposeContainer COMPOSE_CONTAINER = new ComposeContainer(new File("compose.yaml"))
        .withEnv("MONGODB_HOST_PORT", String.valueOf(MONGODB_HOST_PORT))
        .withEnv("AUTH_SERVER_HOST_PORT", String.valueOf(AUTH_SERVER_HOST_PORT))
        .waitingFor("mongodb",
                Wait.forLogMessage(".*Waiting for connections.*", 1).withStartupTimeout(Duration.ofMinutes(2)))
        .waitingFor("auth-server",
                Wait.forLogMessage(".*Started Spring6AuthServerApplication.*", 1)
                    .withStartupTimeout(Duration.ofMinutes(3)))
        .withStartupTimeout(Duration.ofMinutes(3));

    static {
        try {
            COMPOSE_CONTAINER.start();
            waitForAuthServerReadiness();
        }
        catch (RuntimeException ex) {
            COMPOSE_CONTAINER.stop();
            throw ex;
        }
    }

    @Autowired
    WebTestClient webTestClient;

    @Autowired
    ObjectMapper objectMapper;

    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}")
    String issuerUri;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        String mongoUri = "mongodb://root:secret@localhost:" + MONGODB_HOST_PORT + "/sfg?authSource=admin";
        registry.add("spring.mongodb.uri", () -> mongoUri);
        registry.add("spring.mongodb.database", () -> "sfg");
        registry.add("spring.mongodb.host", () -> "localhost");
        registry.add("spring.mongodb.port", () -> MONGODB_HOST_PORT);
        registry.add("spring.mongodb.username", () -> "root");
        registry.add("spring.mongodb.password", () -> "secret");
        String authServerUrl = "http://localhost:" + AUTH_SERVER_HOST_PORT;
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> authServerUrl);
        registry.add("security.auth-server-health-url", () -> authServerUrl);
    }

    @Test
    void testListBeersWithAuthToken() {
        String accessToken = AuthTokenUtil.fetchClientCredentialsAccessToken(objectMapper, issuerUri,
                "messaging-client", "secret", "message.read message.write");

        webTestClient.get()
            .uri(BeerController.BEER_PATH)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
            .exchange()
            .expectStatus()
            .isOk()
            .expectHeader()
            .valueEquals("Content-type", "application/json")
            .expectBody()
            .jsonPath("$.size()")
            .value(size -> assertEquals(3, size));
    }

    @Test
    void testBusyboxServiceIsRunning() {
        assertTrue(COMPOSE_CONTAINER.getContainerByServiceName("busybox").map(ContainerState::isRunning).orElse(false));
    }

    @AfterAll
    static void stopComposeContainer() {
        COMPOSE_CONTAINER.stop();
    }

    private static void waitForAuthServerReadiness() {
        String readinessUrl = "http://localhost:" + AUTH_SERVER_HOST_PORT + "/actuator/health/readiness";
        log.info("Waiting for auth server readiness at {} (mongo port: {})", readinessUrl, MONGODB_HOST_PORT);
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        long deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
        while (System.nanoTime() < deadline) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(readinessUrl))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200 && response.body().contains("\"status\":\"UP\"")) {
                    log.info("Auth server is ready");
                    return;
                }
            }
            catch (Exception ex) {
                log.debug("Auth server readiness check failed: {}", ex.toString());
            }
            sleep(Duration.ofSeconds(1));
        }
        throw new IllegalStateException("Auth server not ready at " + readinessUrl);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for compose services", ex);
        }
    }

    private static int findDistinctPort(int excludedPort) {
        int port = TestSocketUtils.findAvailableTcpPort();
        while (port == excludedPort) {
            port = TestSocketUtils.findAvailableTcpPort();
        }
        return port;
    }

}
