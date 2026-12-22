package jx.wm;

import jx.zero.*;
import jx.devices.fb.*;

public interface WindowManager extends Portal
{
    WWindowInterface createWindow (String cName, PixelRect cFrame, WindowFlags nFlags);
    void postInputEvent (jx.wm.message.WMessage cEvent);
    void handleKeyUp (int nKeyCode);
    void handleKeyDown (int nKeyCode);
    void handleMouseDown (int nButton);
    void handleMouseUp (int nButton);
    void handleMouseMoved (int nDeltaX, int nDeltaY);
    void handleMousePosition (int nPosX, int nPosY);
    int getDisplayWidth();
    int getDisplayHeight();
    void registerHotkeyPlugin(HotkeyPlugin plugin, int keycode) throws TooManyPluginsException;

    /** For the task bar: the windows with a title bar, hidden ones not, minimized ones too, oldest first */
    int[] getWindowIds();
    /** @return the title, or null if the window is gone */
    String getWindowTitle(int id);
    /** @return the id of the window that has the keyboard or had it before the task bar, or 0 */
    int getActiveWindowId();
    /** Shows a window in front of the others, or minimizes it if it is the active one already. */
    void selectWindow(int id);
}
