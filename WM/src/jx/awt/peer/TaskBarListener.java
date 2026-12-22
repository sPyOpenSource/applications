package jx.awt.peer;

/**
 * Gets the messages of the window manager for the task bar, in the thread of
 * the task bar's window.
 */
public interface TaskBarListener {

    /** Windows were opened or closed, or a title or the active window changed. */
    void windowListChanged();

    /** The user pressed the key for the start menu. */
    void openStartMenu();
}
