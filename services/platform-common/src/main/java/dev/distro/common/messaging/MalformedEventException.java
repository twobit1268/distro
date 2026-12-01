package dev.distro.common.messaging;

/** A message that can never be processed, no matter how often it is retried. */
public class MalformedEventException extends RuntimeException {
    public MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
