package jx.awt.peer;


import java.awt.*;
import java.awt.event.*;
import java.awt.image.ColorModel;
import java.awt.image.VolatileImage;
import java.awt.peer.ComponentPeer;
import java.awt.peer.ContainerPeer;
import jx.awt.*;
import sun.java2d.pipe.Region;


/**
 * This class implements a Checkbox peer.
 */
public class JXCheckboxPeer
    extends JXComponentPeer
    implements java.awt.peer.CheckboxPeer {
    
    /** The border around the checkbox's text */
    private final static int BORDER = 2;
    /** The size of the checkbox itself */
    private final static int CHECKSIZE = 13;
    
    /** The checkbox's text */
    private String text;
    /** The flag indicating whether this checkbox is selected or not */
    private boolean selected = false;
    /** Used to avoid a certain infinite loop occasion */
    private boolean checkboxReady = true;
    /** Reference to the controlling CheckboxGroup object */
    private CheckboxGroup group = null;

    

    /** Creates a new JXCheckboxPeer instance */
    public JXCheckboxPeer(Checkbox parent, JXToolkit toolkit) {
	super(toolkit, parent);
	setCheckboxGroup(parent.getCheckboxGroup());
	setState(parent.getState());
	setLabel(parent.getLabel());
	ready = true;
    }




    /** Redraws the checkbox when space key is pressed. */
    public void keyPressed(int keyValue, int rawValue, int modifier) {
	super.keyPressed(keyValue, rawValue, modifier);
	if (keyValue == KeyEvent.VK_SPACE) {
	    peerState = PEER_PRESSED;
	    redraw();
	}
    }

    /** Redraws the checkbox when space key is released. */
    public void keyReleased(int keyValue, int rawValue, int modifier, boolean over) {
	super.keyReleased(keyValue, rawValue, modifier, over);
	if (keyValue == KeyEvent.VK_SPACE) {
	    peerState = (over) ? PEER_HOVER : PEER_NORMAL;
	    redraw();
	}
    }

    /** Sets new checkbox state and sends an item event. */
    public void keyClicked(int keyValue, int rawValue, int modifier) {
	super.keyClicked(keyValue, rawValue, modifier);
	if (keyValue == KeyEvent.VK_SPACE) {
	    int newState;
	    if (group != null) {
		newState = ItemEvent.SELECTED;
	    } else {
		newState = (selected) ? ItemEvent.DESELECTED : ItemEvent.SELECTED;
	    }
	    ((Checkbox) parent).setState((newState == ItemEvent.SELECTED));
	    queue = toolkit.getSystemEventQueue();
	    queue.postEvent(new ItemEvent(((Checkbox) parent),
					  ItemEvent.ITEM_STATE_CHANGED,
					  parent, newState));
	}
    }

    public void mousePressed(int x, int y, int button) {
	super.mousePressed(x, y, button);
	redraw();
    }
    
    public void mouseReleased(int x, int y, int button, boolean over) {
	super.mouseReleased(x, y, button, over);
	redraw();
    }
    
    /** Sets new checkbox state and sends an item event. */
    public void mouseClicked(int x, int y, int button) {
	super.mouseClicked(x, y, button);
	int newState;
	if (group != null) {
	    newState = ItemEvent.SELECTED;
	} else {
	    newState = (selected) ? ItemEvent.DESELECTED : ItemEvent.SELECTED;
	}
	((Checkbox) parent).setState((newState == ItemEvent.SELECTED));
	queue = toolkit.getSystemEventQueue();
	queue.postEvent(new ItemEvent(((Checkbox) parent),
				      ItemEvent.ITEM_STATE_CHANGED,
				      parent, newState));
    }

    public void mouseEntered(int x, int y, int button) {
	super.mouseEntered(x, y, button);
	redraw();
    }

    public void mouseExited(int x, int y, int button) {
	super.mouseExited(x, y, button);
	redraw();
    }

    /** Makes Checkbox traversable to keyboard focus. */
    public boolean isFocusTraversable() {
	return true;
    }

    /** Paints this peer. */
    public void paint(JXGraphics g) {
	boolean grouped = (group != null);
	boolean focus = hasFocus();
	switch (peerState) {
	case PEER_NORMAL:
	    if (grouped)
		paintCheckboxGrouped(g, selected, focus, false, false, false);
	    else
		paintCheckboxUngrouped(g, selected, focus, false, false, false);
	    break;
	case PEER_PRESSED:
	    if (grouped)
		paintCheckboxGrouped(g, selected, focus, true, false, false);
	    else
		paintCheckboxUngrouped(g, selected, focus, true, false, false);
	    break;
	case PEER_HOVER:
	    if (grouped)
		paintCheckboxGrouped(g, selected, focus, false, true, false);
	    else
		paintCheckboxUngrouped(g, selected, focus, false, true, false);
	    break;
	case PEER_DISABLED:
	    if (grouped)
		paintCheckboxGrouped(g, selected, focus, false, false, true);
	    else
		paintCheckboxUngrouped(g, selected, focus, false, false, true);
	    break;
	default:System.out.println("*** unsupported checkbox state!!!");
	}
    }

    /*****************************************************
     * methods implemented from CheckboxPeer              *
     *****************************************************/

    public void setCheckboxGroup(CheckboxGroup group) {
	if (this.group != group) {
	    this.group = group;
	    redraw();
	}
    }

    public void setState(boolean selected) {
	if (!checkboxReady)
	    return;
	if (this.selected != selected) {
	    this.selected = selected;
	    redraw();
	    if (group != null && (selected)) {
		// Use checkboxReady to avoid infinite loops when
		// the same checkbox is switched from "on" to "off"
		// and back
		checkboxReady = false;
		group.setSelectedCheckbox((Checkbox) parent);
		checkboxReady = true;
	    }
	}
    }

    public void setLabel(String text) {
	this.text = text;
	prefWidth = 3 * BORDER + CHECKSIZE + text.length() * CHARWIDTH;
	prefHeight = 2 * BORDER + CHARHEIGHT;
	redraw();
    }
    
    /**************************** DRAWING ****************************/

    /** Paints a grouped checkbox. */
    public void paintCheckboxGrouped(JXGraphics g, boolean selected, boolean focus,
				      boolean pressed, boolean hover, boolean disabled) {
	int x = BORDER;
	int y = (height - CHECKSIZE) / 2;
	FlatPainter.fill(g, 0, 0, width, height, JXColors.normalBgColor);
	// a ring: the border color, or the accent color when selected
	Color ring = disabled ? JXColors.borderColor
	    : selected ? JXColors.accentColor : FlatPainter.border(focus || hover);
	Color inside = disabled ? JXColors.disabledBgColor
	    : selected ? JXColors.accentColor
	    : pressed ? JXColors.buttonPressedColor : JXColors.checkboxBgColor;
	FlatPainter.disc(g, x, y, CHECKSIZE, ring);
	FlatPainter.disc(g, x + 1, y + 1, CHECKSIZE - 2, inside);
	if (selected)
	    FlatPainter.disc(g, x + CHECKSIZE / 2 - 2, y + CHECKSIZE / 2 - 2, 5,
			     disabled ? JXColors.disabledTextColor : JXColors.checkboxFgColor);
	if (disabled)
	    g.setColor(JXColors.disabledTextColor);
	else
	    g.setColor(JXColors.normalTextColor);
	g.drawJXString(text, 2 * BORDER + CHECKSIZE, (height - CHARHEIGHT) / 2);
    }

    /** Paints a ungrouped checkbox. */
    public void paintCheckboxUngrouped(JXGraphics g, boolean selected, boolean focus,
					boolean pressed, boolean hover, boolean disabled) {
	int x = BORDER;
	int y = (height - CHECKSIZE) / 2;
	FlatPainter.fill(g, 0, 0, width, height, JXColors.normalBgColor);
	// a white box, or one in the accent color with a white check mark
	Color border = disabled ? JXColors.borderColor
	    : selected ? JXColors.accentColor : FlatPainter.border(focus || hover);
	Color inside = disabled ? JXColors.disabledBgColor
	    : selected ? JXColors.accentColor
	    : pressed ? JXColors.buttonPressedColor : JXColors.checkboxBgColor;
	FlatPainter.box(g, x, y, CHECKSIZE, CHECKSIZE, inside, border);
	if (selected)
	    FlatPainter.check(g, x, y, CHECKSIZE,
			      disabled ? JXColors.disabledTextColor : JXColors.checkboxFgColor);
	if (disabled)
	    g.setColor(JXColors.disabledTextColor);
	else
	    g.setColor(JXColors.normalTextColor);
	g.drawJXString(text, 2 * BORDER + CHECKSIZE, (height - CHARHEIGHT) / 2);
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
