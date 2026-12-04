package com.kodika.kodikalab.knowledge;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.common.exception.UnauthorizedException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Errores de {@link KnowledgeController}: {@code {message, errors, code?}} como el resto de la API. */
@RestControllerAdvice(assignableTypes = {KnowledgeController.class, BibliographySearchController.class})
public class KnowledgeExceptionHandler {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorResponse(String message, Map<String, String> errors, String code) {
    }

    @ExceptionHandler(FieldValidationException.class)
    public ResponseEntity<ErrorResponse> fields(FieldValidationException exception) {
        return respond(HttpStatus.BAD_REQUEST, exception.getMessage(), exception.getErrors(), null);
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ErrorResponse> badRequest(BadRequestException exception) {
        return respond(HttpStatus.BAD_REQUEST, exception.getMessage(), Map.of(), null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> mismatch(MethodArgumentTypeMismatchException exception) {
        return respond(HttpStatus.BAD_REQUEST, "Los datos enviados deben corregirse",
                Map.of(exception.getName(), "El valor no es válido"), null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> tooLarge(MaxUploadSizeExceededException exception) {
        return respond(HttpStatus.BAD_REQUEST, "Los datos enviados deben corregirse",
                Map.of("file", "El PDF no puede pesar más de 20 MB"), null);
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ErrorResponse> unauthorized(UnauthorizedException exception) {
        return respond(HttpStatus.UNAUTHORIZED, exception.getMessage(), Map.of(), null);
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ErrorResponse> forbidden(ForbiddenException exception) {
        return respond(HttpStatus.FORBIDDEN, exception.getMessage(), Map.of(), null);
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponse> notFound(NotFoundException exception) {
        return respond(HttpStatus.NOT_FOUND, exception.getMessage(), Map.of(), null);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorResponse> conflict(ConflictException exception) {
        return respond(HttpStatus.CONFLICT, exception.getMessage(), Map.of(), null);
    }

    @ExceptionHandler(KnowledgeUnavailableException.class)
    public ResponseEntity<ErrorResponse> unavailable(KnowledgeUnavailableException exception) {
        return respond(HttpStatus.SERVICE_UNAVAILABLE, exception.userMessage() != null ? exception.userMessage()
                : "La búsqueda no pudo completarse; puedes intentarlo de nuevo en unos minutos", Map.of(),
                KnowledgeUnavailableException.CODE);
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    public ResponseEntity<ErrorResponse> serviceUnavailable(ServiceUnavailableException exception) {
        return respond(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), Map.of(), null);
    }

    private static ResponseEntity<ErrorResponse> respond(HttpStatus status, String message, Map<String, String> errors,
                                                         String code) {
        return ResponseEntity.status(status).body(new ErrorResponse(message, errors, code));
    }
}
