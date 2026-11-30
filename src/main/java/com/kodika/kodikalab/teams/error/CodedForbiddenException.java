package com.kodika.kodikalab.teams.error;

import com.kodika.kodikalab.common.exception.ForbiddenException;

/** Prohibición (403) con código estable; sigue siendo una {@link ForbiddenException}. */
public class CodedForbiddenException extends ForbiddenException implements CodedException {

    private final TeamsErrorCode errorCode;

    public CodedForbiddenException(TeamsErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    @Override
    public TeamsErrorCode errorCode() {
        return errorCode;
    }
}
