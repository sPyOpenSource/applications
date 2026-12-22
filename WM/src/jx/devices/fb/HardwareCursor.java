package jx.devices.fb;

/**
 * A mouse pointer that the graphics hardware lays over the picture. A FramebufferDevice that has
 * one also implements this; the window manager then draws no pointer itself.
 */
public interface HardwareCursor {

    /**
     * Sets the image, one 0xAARRGGBB value per pixel (alpha 0 is transparent), and shows the pointer.
     *
     * @return false if the hardware cannot show it; the window manager has to draw the pointer then
     */
    boolean setCursorImage(int[] argb, int width, int height);

    /** Moves the left upper corner of the image to this place, which may be outside of the screen */
    void moveCursor(int x, int y);
}
