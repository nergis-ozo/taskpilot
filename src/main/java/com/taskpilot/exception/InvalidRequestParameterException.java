package com.taskpilot.exception;

/**
 * A request parameter has a well-formed value that the application cannot
 * serve. Only the parameter name is kept; the rejected value is never echoed.
 */
public class InvalidRequestParameterException extends RuntimeException {

    private final String parameterName;

    public InvalidRequestParameterException(String parameterName) {
        super("Invalid request parameter: " + parameterName);
        this.parameterName = parameterName;
    }

    public String getParameterName() {
        return parameterName;
    }
}
