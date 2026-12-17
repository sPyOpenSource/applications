package java.nio;

/**
 * Thrown when a content-changing method is called on a read-only buffer.
 */
public class ReadOnlyBufferException extends UnsupportedOperationException {
    public ReadOnlyBufferException() {
    }
}
