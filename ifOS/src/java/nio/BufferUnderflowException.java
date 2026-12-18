package java.nio;

/**
 * Thrown when a relative get goes past the buffer's limit.
 */
public class BufferUnderflowException extends RuntimeException {
    public BufferUnderflowException() {
    }
}
