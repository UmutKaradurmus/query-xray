package dev.karadurmus.queryxray.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@RestController
class QueryController {

    private final List<CuratedQuery> queries;

    QueryController(JsonMapper json) throws IOException {
        try (InputStream in = new ClassPathResource("queries.json").getInputStream()) {
            this.queries = json.readValue(in, new TypeReference<List<CuratedQuery>>() {
            });
        }
    }

    @GetMapping("/api/queries")
    List<CuratedQuery> queries() {
        return queries;
    }
}
