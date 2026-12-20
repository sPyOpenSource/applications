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
 * This class implements the Panel peer. Beside this implementation,
 * it also supports an extended panel interface, which can be used by
 * using the jx.awt.ExtendedPanel class.
 */
public class JXPanelPeer 
    extends JXContainerPeer
    implements java.awt.peer.PanelPeer {



    /** Creates a new JXPanelPeer instance */
    public JXPanelPeer(Panel parent, JXToolkit toolkit) {
	super(toolkit, parent);
	ready = true;
    }


    /**
     * Paints this peer.
     */
    public void paint(JXGraphics g) {
	paintPanel(g);
    }

    /**
     * Sets the insets according to the type of panel.
     */
    public Insets insets() {
	if (parent instanceof jx.awt.ExtendedPanel) {
	    return (((ExtendedPanel) parent).getTitle() == null)
		? new Insets(5, 5, 5, 5)
		: new Insets(CHARHEIGHT + 2, 5, 5, 5);
	} else
	    return new Insets(0, 0, 0, 0);
    }
    
    /**
     * Returns the preferred size of the panel.
     */
    public Dimension getPreferredSize() {
	return new Dimension(0, 0);
    }

    /**************************** DRAWING *****************************/

    /**
     * Paints the panel.
     */
    private void paintPanel(JXGraphics g) {
	g.setColor(JXColors.normalBgColor);
	g.fillRect(0, 0, width - 1, height - 1);
	
	if (parent instanceof jx.awt.ExtendedPanel) {
	    String s = ((ExtendedPanel) parent).getTitle();
	    int h = (s != null) ? (CHARHEIGHT + 2) : 5;
	    int y = h / 2;

	    // the flat look draws every kind of border as one line
	    g.setColor(JXColors.borderColor);
	    switch (((ExtendedPanel) parent).getBorderType()) {
	    case ExtendedPanel.BORDER_LINE:
	    case ExtendedPanel.BORDER_RAISED:
	    case ExtendedPanel.BORDER_LOWERED:
	    case ExtendedPanel.BORDER_ETCHED:
		g.drawRect(2, y, width - 5, height - 3 - y);
		break;
	    case ExtendedPanel.BORDER_NONE:
	    default:
		break;
	    }
	    if (s != null) {
		g.setColor(JXColors.normalBgColor);
		g.fillRect(7, 0, s.length() * CHARWIDTH + 6, h);
		g.setColor(JXColors.normalTextColor);
		g.drawJXString(s, 10, 1);
	    }
	}
    }

    public void beginLayout() {

        // nothing to do in JX

    }

    public void endLayout() {

        // nothing to do in JX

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
