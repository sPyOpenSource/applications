package java.nio;

/**
 * Thrown when a relative put goes past the buffer's limit.
 */
public class BufferOverflowException extends RuntimeException {
    public BufferOverflowException() {
    }
}
