package dev.orthlib.storage;

/** A structure that does not decode or does not pass its checks. Internal: callers turn it into a typed result. */
final class FormatException extends Exception {
    private static final long serialVersionUID = 1L;

    FormatException(String message) {
        super(message, null, false, false);
    }
}
