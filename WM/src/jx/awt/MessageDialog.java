package jx.awt;


import java.awt.*;
import java.awt.event.*;


/**
 * This class implements a simple dialog window that informs
 * the user. It only provides one button to leave the dialog.
 */
public class MessageDialog {
    
    private MessageDialog() {
	// this class can't be instanciated
	// it just offers some common static
	// message dialogs
    }

    /**
     * Centers the frame relative to the screen.
     */
    private static void centerFrame(Frame f) {
	Rectangle r = f.getBounds();
	Dimension s = Toolkit.getDefaultToolkit().getScreenSize();
	f.setBounds((s.width - r.width) / 2, (s.height - r.height)/ 2,
		    r.width, r.height);
    }

    /**
     * Opens a new info dialog. The window can be closed by pressing the button
     * or by pressing the window close button. The info text may contain more
     * than one line (separated by '\n') as it uses a ExtendedLabel to display
     * the text.
     */
    public static void infoMessageDialog(String fText, String text, String bText) {
	show(fText, text, bText, null, null);
    }

    /**
     * Asks before an action. The action is performed when the user presses the
     * button for it, or Enter; the other button, Escape and the close button of
     * the window do nothing but close the dialog.
     */
    public static void confirmDialog(String fText, String text, String actionText,
				     String cancelText, ActionListener action) {
	show(fText, text, actionText, cancelText, action);
    }

    private static void show(String fText, String text, String bText, String cancelText,
			     final ActionListener action) {
	ExtendedLabel l = new ExtendedLabel(text);
	final Button b = new Button("  " + bText + "  ");
	final Frame f = new Frame(fText);
	Panel p = new Panel();
	f.add(l, BorderLayout.CENTER);
	f.add(p, BorderLayout.SOUTH);
	p.add(b);
	ActionListener close = new ActionListener() {
		public void actionPerformed(ActionEvent e) {
		    f.dispose();
		    if (action != null && e.getSource() == b)
			action.actionPerformed(e);
		}
	    };
	KeyListener escape = new KeyAdapter() {
		public void keyPressed(KeyEvent e) {
		    if (e.getKeyCode() == KeyEvent.VK_ESCAPE)
			f.dispose();
		}
	    };
	b.addActionListener(close);
	b.addKeyListener(escape);
	if (cancelText != null) {
	    Button c = new Button("  " + cancelText + "  ");
	    p.add(c);
	    c.addActionListener(close);
	    c.addKeyListener(escape);
	}
	f.addWindowListener(new WindowAdapter() {
		public void windowClosing(WindowEvent e) {
		    f.dispose();
		}
	    });
	
	f.pack();
	centerFrame(f);
	f.setResizable(false);
	b.requestFocus();
	f.show();
    }
}
