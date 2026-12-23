package dev.karadurmus.queryxray.api;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.karadurmus.queryxray.config.XrayProperties;
import dev.karadurmus.queryxray.lab.AnalysisEvent;
import dev.karadurmus.queryxray.lab.Analyzer;
import dev.karadurmus.queryxray.lab.QueryRejectedException;
import jakarta.validation.Valid;

/** One request, one analysis, answered as a stream of server-sent events. */
@RestController
@RequestMapping("/api/analyses")
class AnalysisController {

    private static final Logger log = LoggerFactory.getLogger(AnalysisController.class);
    private static final long STREAM_TIMEOUT_MS = 10 * 60_000;

    private final Analyzer analyzer;
    private final int maxSqlLength;

    AnalysisController(Analyzer analyzer, XrayProperties properties) {
        this.analyzer = analyzer;
        this.maxSqlLength = properties.maxSqlLength();
    }

    /** Mistakes in the SQL are answered with a problem document before the stream starts. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    SseEmitter analyze(@Valid @RequestBody AnalysisRequest request) {
        String sql = request.sql().strip();
        if (sql.length() > maxSqlLength) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
                    "The statement is longer than " + maxSqlLength + " characters.");
        }
        Analyzer.Slot slot = analyzer.reserve();
        try {
            analyzer.check(sql);
        } catch (RuntimeException e) {
            slot.close();
            throw e;
        }
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        Thread.ofVirtual().name("analysis").start(() -> stream(sql, emitter, slot));
        return emitter;
    }

    private void stream(String sql, SseEmitter emitter, Analyzer.Slot slot) {
        try (slot) {
            analyzer.analyze(sql, event -> send(emitter, event.name(), event));
            emitter.complete();
        } catch (UncheckedIOException e) {
            log.info("The client went away; analysis abandoned");
        } catch (QueryRejectedException e) {
            // For example a statement timeout: it planned fine but did not finish.
            send(emitter, "problem", ProblemHandler.rejected(e));
            emitter.complete();
        } catch (RuntimeException e) {
            log.error("Analysis failed", e);
            emitter.completeWithError(e);
        }
    }

    private static void send(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
