package com.taskpilot.exception;

/**
 * The request conflicts with the current state of the data; mapped to 409.
 * The message is returned to the client, so it must not contain sensitive data.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
