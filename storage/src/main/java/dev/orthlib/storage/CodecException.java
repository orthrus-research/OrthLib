package dev.orthlib.storage;

/** A payload that its codec refuses to decode. A read reports it as a corrupt record. */
public final class CodecException extends Exception {
    private static final long serialVersionUID = 1L;

    public CodecException(String message) {
        super(message);
    }
}
