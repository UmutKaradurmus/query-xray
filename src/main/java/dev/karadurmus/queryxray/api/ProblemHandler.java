package dev.karadurmus.queryxray.api;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import dev.karadurmus.queryxray.lab.LabBusyException;
import dev.karadurmus.queryxray.lab.QueryRejectedException;

/** Every error leaves as RFC 9457 problem details; Spring's own are handled by the base class. */
@RestControllerAdvice
class ProblemHandler extends ResponseEntityExceptionHandler {

    static ProblemDetail rejected(QueryRejectedException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
        problem.setTitle("PostgreSQL rejected the statement");
        problem.setProperty("sqlState", e.sqlState());
        return problem;
    }

    @ExceptionHandler
    ProblemDetail onRejected(QueryRejectedException e) {
        return rejected(e);
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> onBusy(LabBusyException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "10")
                .body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage()));
    }
}
