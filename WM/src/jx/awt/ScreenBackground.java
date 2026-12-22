package jx.awt;

import java.awt.*;

public class ScreenBackground
    extends Frame {
    
    private String picName = "backgrnd.ppm";
    
    
    public ScreenBackground() {}
    
    
    
    public void show() {
	// Show waiting window
	Frame wf = new Frame("Loading screen...");
	wf.setSize(400, 0);
	wf.setLocation(200, 200);
	wf.show();
	// initialize window
	Toolkit tk = Toolkit.getDefaultToolkit();
	Dimension scr = tk.getScreenSize();
	Image bckgnd = tk.getImage(picName);
	// get new Canvas showing picture in screen size
	ImageCanvas ic1 = new ImageCanvas(bckgnd,
					  scr.width,
					  scr.height);
	add(ic1);
	addNotify();
	// hide border, before the size is set: a title bar would push the window down
	((jx.awt.peer.JXFramePeer) getPeer()).showBorder(false);
	// programs may have opened their windows already: stay behind them
	((jx.awt.peer.JXFramePeer) getPeer()).addWindowFlags(jx.wm.WindowFlags.WND_BACKMOST);
	pack();
	// set size to whole screen
	setBounds(0, 0, scr.width, scr.height);
	// close waiting window and show frame
	wf.dispose();
	super.show();
    }
}
