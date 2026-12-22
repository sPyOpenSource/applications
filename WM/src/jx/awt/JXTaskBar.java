package jx.awt;

import java.awt.*;
import java.awt.event.*;
import jx.awt.peer.*;
import jx.wm.WindowFlags;
import jx.wm.WindowManager;
import jx.zero.InitialNaming;
import jx.zero.LookupHelper;


/**
 * The task bar at the lower border of the screen: the start button with its
 * menu, a button for each window, and the time.
 */
public class JXTaskBar 
    implements MouseListener, TaskBarListener {

    private static final int HEIGHT = 28;

    final private Frame taskFrame;
    final private Button taskButton;
    final private PopupMenu taskMenu;
    final private TaskStrip strip;
    

    public JXTaskBar() {
	taskFrame = new Frame();
	taskButton = new Button(" Start ");
	taskMenu = new PopupMenu("Start Menu");
	strip = new TaskStrip((WindowManager) LookupHelper.waitUntilPortalAvailable(
				  InitialNaming.getInitialNaming(), "WindowManager"), HEIGHT);

	taskButton.add(taskMenu);
	taskButton.addMouseListener(this);
	taskFrame.setLayout(new BorderLayout(6, 0));
	taskFrame.add(taskButton, BorderLayout.WEST);
	taskFrame.add(strip, BorderLayout.CENTER);
    }
    
    public void mouseReleased(MouseEvent e) {
	taskMenu.show(taskButton, 0, -1);
    }

    public void mousePressed(MouseEvent e) {}
    public void mouseClicked(MouseEvent e) {}
    public void mouseEntered(MouseEvent e) {}
    public void mouseExited(MouseEvent e) {}
    public void mouseMoved(MouseEvent e) {}

    public void windowListChanged() {
	strip.repaint();
    }

    public void openStartMenu() {
	// the same key closes the menu again
	MenuHandler mh = ((JXToolkit) Toolkit.getDefaultToolkit()).getMenuHandler();
	if (mh.isMenuOpen())
	    mh.deleteOpenMenus();
	else
	    taskMenu.show(taskButton, 0, -1);
    }

    public void add(MenuItem m) {
	taskMenu.add(m);
    }

    public void addSeparator() {
	taskMenu.addSeparator();
    }

    public void show() {
	taskFrame.pack();
	JXFramePeer peer = ((JXFramePeer) taskFrame.getPeer());
	peer.showBorder(false);
	peer.addWindowFlags(WindowFlags.WND_TASKBAR);
	peer.setTaskBarListener(this);
	Dimension resolution = Toolkit.getDefaultToolkit().getScreenSize();
	System.out.println("Screen resolution is " + resolution.width + "x" + resolution.height);
	// place taskbar in lower screen border
	taskFrame.setBounds(0, resolution.height - HEIGHT, resolution.width, HEIGHT);
	taskFrame.show();
	new ClockThread(strip).start();
    }
}
