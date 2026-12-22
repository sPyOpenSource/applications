package jx.awt;

import java.awt.*;
import java.awt.event.*;
import java.util.StringTokenizer;

import jx.devices.BluetoothControl;
import jx.zero.InitialNaming;
import jx.zero.Naming;

/**
 * Pairs a Bluetooth mouse: shows what the driver does, with buttons to start, to stop and to forget
 * the paired mice. There is only one such window.
 */
final class BluetoothWindow implements ActionListener, Runnable {

    private static final int WIDTH = 480;
    private static final int HEIGHT = 230;
    /** Characters in a line of the label */
    private static final int COLUMNS = 56;

    private static BluetoothWindow instance;

    private final BluetoothControl control;
    private final BluetoothControl status;
    private final ExtendedLabel label = new ExtendedLabel("...");
    private final Button pair = new Button("  Pair a mouse  ");
    private final Button cancel = new Button("  Stop  ");
    private final Button forget = new Button("  Forget all  ");
    /** null while the window is closed */
    private Frame frame;

    private BluetoothWindow(BluetoothControl control, BluetoothControl status) {
	this.control = control;
	this.status = status;
	pair.addActionListener(this);
	cancel.addActionListener(this);
	forget.addActionListener(this);
    }

    static void open() {
	if (instance == null) {
	    final Naming naming = InitialNaming.getInitialNaming();
	    final BluetoothControl control = (BluetoothControl) naming.lookup(BluetoothControl.PORTAL_NAME);
	    final BluetoothControl status = (BluetoothControl) naming.lookup(BluetoothControl.STATUS_NAME);
	    if (control == null || status == null) {
		MessageDialog.infoMessageDialog("Bluetooth", "Bluetooth is not available.", "OK");
		return;
	    }
	    instance = new BluetoothWindow(control, status);
	    new Thread(instance, "Bluetooth window").start();
	}
	instance.show();
    }

    private void show() {
	if (frame != null) {
	    frame.toFront();
	    return;
	}
	final Frame f = new Frame("Bluetooth");
	final Panel buttons = new Panel();
	buttons.add(pair);
	buttons.add(cancel);
	buttons.add(forget);
	label.setText(wrap(control.getStatus()));
	f.add(label, BorderLayout.CENTER);
	f.add(buttons, BorderLayout.SOUTH);
	f.addWindowListener(new WindowAdapter() {
		public void windowClosing(WindowEvent e) {
		    close();
		}
	    });
	f.pack();
	final Dimension s = Toolkit.getDefaultToolkit().getScreenSize();
	f.setBounds((s.width - WIDTH) / 2, (s.height - HEIGHT) / 2, WIDTH, HEIGHT);
	f.setResizable(false);
	pair.requestFocus();
	f.show();
	frame = f;
    }

    /** The driver goes on with what it does */
    private void close() {
	final Frame f = frame;
	frame = null;
	if (f != null)
	    f.dispose();
    }

    /** Shows each new status */
    public void run() {
	String last = null;
	while (true) {
	    last = status.waitForStatus(last);
	    if (frame != null)
		label.setText(wrap(last));
	}
    }

    public void actionPerformed(ActionEvent e) {
	final Object source = e.getSource();
	if (source == pair) {
	    control.startPairing();
	} else if (source == cancel) {
	    control.cancelPairing();
	} else if (source == forget) {
	    MessageDialog.confirmDialog("Bluetooth", "Forget all paired mice?\nThey must be paired again after that.",
					"Forget all", "Cancel", new ActionListener() {
					    public void actionPerformed(ActionEvent e) {
						control.forgetAll();
					    }
					});
	}
    }

    /** The label does not break long lines by itself */
    private static String wrap(String text) {
	final StringBuffer result = new StringBuffer();
	final StringTokenizer lines = new StringTokenizer(text, "\n");
	while (lines.hasMoreTokens()) {
	    final StringTokenizer words = new StringTokenizer(lines.nextToken(), " ");
	    int column = 0;
	    while (words.hasMoreTokens()) {
		final String word = words.nextToken();
		if (column > 0 && column + 1 + word.length() > COLUMNS) {
		    result.append('\n');
		    column = 0;
		} else if (column > 0) {
		    result.append(' ');
		    column++;
		}
		result.append(word);
		column += word.length();
	    }
	    result.append('\n');
	}
	return result.toString();
    }
}
