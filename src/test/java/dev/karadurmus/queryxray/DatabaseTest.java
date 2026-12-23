package dev.karadurmus.queryxray;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole application against the same PostgreSQL image compose uses, with a twentieth of the data. One
 * container and one Spring context serve every subclass.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.placeholders.scale=0.05", "xray.timed-runs=3", "xray.probe-rows=500",
        "xray.query-timeout=4s" })
public abstract class DatabaseTest {

    private static final PostgreSQLContainer POSTGRES;

    static {
        String image = new ImageFromDockerfile("query-xray-db:test", false)
                .withFileFromPath(".", Path.of("db")).get();
        POSTGRES = new PostgreSQLContainer(DockerImageName.parse(image).asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("xray");
        POSTGRES.setCommand("postgres", "-c", "jit=off", "-c", "work_mem=1MB", "-c", "random_page_cost=1.1",
                "-c", "fsync=off");
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    }

    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    protected int port;

    private final HttpClient http = HttpClient.newHttpClient();

    public record Event(String name, JsonNode data) {
    }

    public record Answer(int status, String contentType, String body) {

        public List<Event> events() {
            List<Event> events = new ArrayList<>();
            for (String block : body.split("\n\n")) {
                String name = block.lines().filter(l -> l.startsWith("event:")).findFirst().map(l -> l.substring(6))
                        .orElse(null);
                if (name != null) {
                    String data = block.lines().filter(l -> l.startsWith("data:")).map(l -> l.substring(5))
                            .reduce("", String::concat);
                    events.add(new Event(name, JSON.readTree(data)));
                }
            }
            return events;
        }

        public JsonNode json() {
            return JSON.readTree(body);
        }
    }

    protected HttpRequest analysis(String sql) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/analyses"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(java.util.Map.of("sql", sql))))
                .build();
    }

    protected Answer analyze(String sql) {
        return send(analysis(sql));
    }

    protected Answer get(String path) {
        return send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build());
    }

    private Answer send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Answer(response.statusCode(),
                    response.headers().firstValue("Content-Type").orElse(""), response.body());
        } catch (IOException | InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
