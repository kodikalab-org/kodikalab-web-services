package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.competitions.CompetitionExceptionHandler.ErrorResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Da forma a los errores de clave en cualquier controlador (clasificación, problemas asignados, resoluciones):
 * 403 con {@code message} y un {@code code} estable.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ContestKeyExceptionHandler {
    @ExceptionHandler(ContestKeyRequiredException.class)
    public ResponseEntity<ErrorResponse> required(ContestKeyRequiredException exception) {
        return response(exception.getMessage(), ContestKeyRequiredException.CODE);
    }

    @ExceptionHandler(ContestKeyInvalidException.class)
    public ResponseEntity<ErrorResponse> invalid(ContestKeyInvalidException exception) {
        return response(exception.getMessage(), ContestKeyInvalidException.CODE);
    }

    private static ResponseEntity<ErrorResponse> response(String message, String code) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ErrorResponse(message, Map.of(), code));
    }
}
