package dev.orthlib.api.presentation;

import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;

import java.io.IOException;
import java.io.EOFException;
import java.io.FileNotFoundException;

/** A supplied presentation document violates its schema; the message includes the property path. */
public final class ManifestException extends IOException {

    public ManifestException(String path, String message) {
        super(safeMessage(path, message));
    }

    public ManifestException(String path, String message, Throwable cause) {
        super(safeMessage(path, message), diagnosticCause(cause));
    }

    private static String safeMessage(String path, String message) {
        return DecodeProblem.boundedText(path, DecodePath.MAX_CHARACTERS) + ": " +
            DecodeProblem.boundedText(message, 256);
    }

    private static Throwable diagnosticCause(Throwable cause) {
        // Schema/parser exceptions can quote the entire supplied value. Keep the failure category only.
        IOException safe = cause instanceof FileNotFoundException ? new FileNotFoundException("Resource stream unavailable") :
            cause instanceof EOFException ? new EOFException("Unexpected end of input") :
                new IOException(DecodeProblem.boundedText(cause.getClass().getName(), 128));
        safe.setStackTrace(new StackTraceElement[0]);
        return safe;
    }

}
