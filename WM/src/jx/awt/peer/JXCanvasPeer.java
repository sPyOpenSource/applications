package jx.awt.peer;


import java.awt.*;
import java.awt.event.FocusEvent;
import java.awt.event.PaintEvent;
import java.awt.image.ColorModel;
import java.awt.image.VolatileImage;
import java.awt.peer.ComponentPeer;
import java.awt.peer.ContainerPeer;
import jx.awt.*;
import sun.java2d.pipe.Region;


/**
 * This class implements a Canvas peer.
 */
public class JXCanvasPeer
    extends JXComponentPeer
    implements java.awt.peer.CanvasPeer {

    
    /** Creates a new JXCanvasPeer instance */
    public JXCanvasPeer(Canvas parent, JXToolkit toolkit) {
	super(toolkit, parent);
	ready = true;
    }


    /** Paints this peer. */
    public void paint(JXGraphics g) {
	paintCanvas(g);
    }

    /************************* DRAWING ***************************/

    /** Paints the Canvas (only the peer part!) */
    public void paintCanvas(JXGraphics g) {
	// Drawing is not necessary, as JXFramePeer already
	// cleaned the background, and all real drawing
	// should occur at the user level.
	// The AWT user part of the Canvas is drawn
	// by the Canvas itself.
    }

    public GraphicsConfiguration getAppropriateGraphicsConfiguration(GraphicsConfiguration gc) {

    	return gc;

    }

    public boolean isObscured() {

    	return false;

    }

    public boolean canDetermineObscurity() {

    	return false;

    }

    public void setBounds(int x, int y, int width, int height, int op) {

        // nothing to do in JX

    }

    public void coalescePaintEvent(PaintEvent e) {

        // nothing to do in JX

    }

    public ColorModel getColorModel() {

    	return null;

    }

    public FontMetrics getFontMetrics(Font font) {

    	return null;

    }

    public void setFont(Font f) {

        // nothing to do in JX

    }

    public void updateCursorImmediately() {

        // nothing to do in JX

    }

    public boolean requestFocus(Component lightweightChild, boolean temporary, boolean focusedWindowChangeAllowed, long time, FocusEvent.Cause cause) {

    	return false;

    }

    public boolean isFocusable() {

    	return false;

    }

    public Image createImage(int width, int height) {

    	return null;

    }

    public VolatileImage createVolatileImage(int width, int height) {

    	return null;

    }

    public GraphicsConfiguration getGraphicsConfiguration() {

    	return null;

    }

    public boolean handlesWheelScrolling() {

    	return false;

    }

    public void createBuffers(int numBuffers, BufferCapabilities caps) throws AWTException {

        // nothing to do in JX

    }

    public Image getBackBuffer() {

    	return null;

    }

    public void flip(int x1, int y1, int x2, int y2, BufferCapabilities.FlipContents flipAction) {

        // nothing to do in JX

    }

    public void destroyBuffers() {

        // nothing to do in JX

    }

    public void reparent(ContainerPeer newContainer) {

        // nothing to do in JX

    }

    public boolean isReparentSupported() {

    	return false;

    }

    public void layout() {

        // nothing to do in JX

    }

    public void applyShape(Region shape) {

        // nothing to do in JX

    }

    public void setZOrder(ComponentPeer above) {

        // nothing to do in JX

    }

    public boolean updateGraphicsData(GraphicsConfiguration gc) {

    	return false;

    }
}
