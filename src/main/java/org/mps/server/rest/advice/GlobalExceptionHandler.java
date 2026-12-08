package org.mps.server.rest.advice;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import java.util.List;
import java.util.Objects;

import org.mps.server.model.AccessDeniedException;
import org.mps.server.model.ConflictException;
import org.mps.server.model.Diagnostic;
import org.mps.server.model.InvalidInputException;
import org.mps.server.model.MergeReport;
import org.mps.server.model.NotFoundException;
import org.mps.server.model.UnavailableException;
import org.mps.server.model.ValidationException;
import org.mps.server.rest.dto.DiagnosticDto;
import org.mps.server.rest.dto.ErrorBodyDto;
import org.mps.server.rest.dto.MergeChangeKindDto;
import org.mps.server.rest.dto.MergeConflictDto;
import org.mps.server.rest.dto.MergeModelChangeDto;
import org.mps.server.rest.dto.MergeReportDto;
import org.mps.server.rest.dto.MergeRootChangeDto;
import org.mps.server.rest.dto.MergeStatusDto;
import org.mps.server.rest.dto.RootSummaryDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @JsonInclude(
            JsonInclude.Include.NON_EMPTY)
    public record ErrorEnvelope(
            String error,
            MergeReportDto report,
            List<DiagnosticDto> diagnostics,
            String requestId) {
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorEnvelope> forbidden(AccessDeniedException failure) {
        return error(403, failure.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorEnvelope> notFound(NotFoundException failure) {
        return error(404, failure.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorEnvelope> conflict(ConflictException failure) {
        return ResponseEntity.status(409).body(new ErrorEnvelope(failure.getMessage(), toReportDto(failure.report()), toDiagnosticDtos(failure.diagnostics()), null));
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ErrorEnvelope> validation(ValidationException failure) {
        return ResponseEntity.status(422).body(new ErrorEnvelope(failure.getMessage(), null, toDiagnosticDtos(failure.diagnostics()), null));
    }

    @ExceptionHandler(UnavailableException.class)
    public ResponseEntity<ErrorEnvelope> unavailable(UnavailableException failure) {
        return ResponseEntity.status(503).header(HttpHeaders.RETRY_AFTER, "1").body(new ErrorEnvelope(failure.getMessage(), null, List.of(), null));
    }

    @ExceptionHandler({InvalidInputException.class, IllegalArgumentException.class})
    public ResponseEntity<ErrorEnvelope> invalidInput(RuntimeException failure) {
        return error(400, failure.getMessage() == null ? "Invalid request." : failure.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorEnvelope> invalidBody(MethodArgumentNotValidException failure) {
        final var field = failure.getBindingResult().getFieldError();
        return error(400, field == null ? "Check the request fields." : field.getField() + " " + field.getDefaultMessage() + ".");
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorEnvelope> invalidParameters(HandlerMethodValidationException failure) {
        final var invalid = failure.getParameterValidationResults().getFirst();
        final String argument = invalid.getMethodParameter().getParameterName();
        final String requirement = invalid.getResolvableErrors().getFirst().getDefaultMessage();
        return error(400, argument + " " + requirement + ".");
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorEnvelope> constraintViolation(ConstraintViolationException failure) {
        final var violation = failure.getConstraintViolations().stream().findFirst().orElse(null);
        return error(400, violation == null ? "Invalid request parameters." : violation.getPropertyPath() + " " + violation.getMessage() + ".");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorEnvelope> missingParameter(MissingServletRequestParameterException failure) {
        return error(400, failure.getParameterName() + " is required.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorEnvelope> malformedParameter(MethodArgumentTypeMismatchException failure) {
        return error(400, "Invalid " + failure.getName() + ". Check the parameter type.");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorEnvelope> unreadable(HttpMessageNotReadableException failure) {
        if (failure.contains(RequestTraceFilter.SizeLimitExceededException.class)) {
            return error(413, "Request exceeds 32 MB.");
        }
        return error(400, "Send a JSON object with the required fields and valid field types.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorEnvelope> unsupportedMediaType() {
        return error(415, "Send an application/json request.");
    }

    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<ErrorEnvelope> endpointNotFound() {
        return error(404, "Endpoint was not found.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorEnvelope> unexpected(Exception failure, HttpServletRequest request) {
        final String id = Objects.toString(request.getAttribute(RequestTraceFilter.REQUEST_ID), "");
        LOG.error("Request {} failed ({} {})", id, request.getMethod(), request.getRequestURI(), failure);
        return ResponseEntity.internalServerError().body(new ErrorEnvelope("The server could not complete this request. Use the request ID to find it in the server log.", null,
                List.of(), id));
    }

    private static ResponseEntity<ErrorEnvelope> error(int status, String message) {
        return ResponseEntity.status(status).body(new ErrorEnvelope(message, null, List.of(), null));
    }

    private static List<DiagnosticDto> toDiagnosticDtos(List<Diagnostic> diagnostics) {
        if (diagnostics == null || diagnostics.isEmpty()) {
            return List.of();
        }
        return diagnostics.stream().map(d -> new DiagnosticDto(d.message()).model(d.model()).node(d.node()).feature(d.feature())).toList();
    }

    private static MergeReportDto toReportDto(MergeReport report) {
        if (report == null) {
            return null;
        }
        final var roots = report.roots().stream()
                .map(r -> new MergeRootChangeDto(new RootSummaryDto(r.root().id(), r.root().folder(), r.root().label(), r.root().concept()))
                        .kind(r.kind() == null ? null : MergeChangeKindDto.fromValue(r.kind().wire()))
                        .model(r.model()))
                .toList();
        final var conflicts = report.conflicts().stream().map(c -> new MergeConflictDto(c.message()).root(c.root()).node(c.node()).model(c.model())).toList();
        final var models = report.models().stream()
                .map(m -> new MergeModelChangeDto(m.model(), m.name(), MergeChangeKindDto.fromValue(m.kind().wire())))
                .toList();
        return new MergeReportDto(MergeStatusDto.fromValue(report.status().wire()), report.before(), report.after(), roots, conflicts)
                .target(report.target()).models(models.isEmpty() ? null : models);
    }
}
