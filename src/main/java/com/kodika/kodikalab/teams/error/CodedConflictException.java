package com.kodika.kodikalab.teams.error;

import com.kodika.kodikalab.common.exception.ConflictException;

/** Conflicto (409) con código estable; sigue siendo una {@link ConflictException} para el resto de la aplicación. */
public class CodedConflictException extends ConflictException implements CodedException {

    private final TeamsErrorCode errorCode;

    public CodedConflictException(TeamsErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    @Override
    public TeamsErrorCode errorCode() {
        return errorCode;
    }
}
