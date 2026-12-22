package jx.awt;

import java.awt.*;
import java.awt.event.*;
import java.util.StringTokenizer;

import jx.devices.NetworkControl;
import jx.zero.InitialNaming;
import jx.zero.Naming;

/**
 * The network manager: shows the state of the network and the wireless networks in the neighbourhood,
 * and joins one of them. There is only one such window.
 */
final class NetworkWindow implements ActionListener, ItemListener, Runnable {

    private static final String TITLE = "Network";
    private static final int WIDTH = 520;
    private static final int HEIGHT = 440;
    /** Without a wireless card */
    private static final int LOW_HEIGHT = 200;
    /** Characters in a line of the label */
    private static final int COLUMNS = 60;
    /** The label has always so many lines, so that the layout stays */
    private static final int STATUS_LINES = 5;

    private static NetworkWindow instance;

    private final NetworkControl control;
    private final NetworkControl status;
    private final boolean wifi;
    private final ExtendedLabel label = new ExtendedLabel("...");
    private final List list = new List(8);
    private final TextField name = new TextField(32);
    private final TextField password = new TextField(32);
    private final Checkbox save = new Checkbox("Save on the USB stick (as readable text)", true);
    private final Button scan = new Button("  Look for networks  ");
    private final Button connect = new Button("  Connect  ");
    private final Button disconnect = new Button("  Disconnect  ");
    /** The names and problems of the networks in the list */
    private String[] names = new String[0];
    private String[] problems = new String[0];
    private String shownNetworks = "";
    /** null while the window is closed */
    private Frame frame;

    private NetworkWindow(NetworkControl control, NetworkControl status) {
	this.control = control;
	this.status = status;
	this.wifi = control.hasWiFi();
	password.setEchoChar('*');
	list.addItemListener(this);
	list.addActionListener(this);
	password.addActionListener(this);
	scan.addActionListener(this);
	connect.addActionListener(this);
	disconnect.addActionListener(this);
    }

    static void open() {
	if (instance == null) {
	    final Naming naming = InitialNaming.getInitialNaming();
	    final NetworkControl control = (NetworkControl) naming.lookup(NetworkControl.PORTAL_NAME);
	    final NetworkControl status = (NetworkControl) naming.lookup(NetworkControl.STATUS_NAME);
	    if (control == null || status == null) {
		MessageDialog.infoMessageDialog(TITLE, "The network manager is not available.", "OK");
		return;
	    }
	    instance = new NetworkWindow(control, status);
	    new Thread(instance, "Network window").start();
	}
	instance.show();
    }

    private void show() {
	if (frame != null) {
	    frame.toFront();
	    return;
	}
	final Frame f = new Frame(TITLE);
	label.setText(fill(wrap(control.getStatus())));
	if (wifi) {
	    final Panel labels = new Panel(new GridLayout(2, 1, 4, 4));
	    labels.add(new Label("Network"));
	    labels.add(new Label("Password"));
	    final Panel fields = new Panel(new GridLayout(2, 1, 4, 4));
	    fields.add(name);
	    fields.add(password);
	    final Panel input = new Panel(new BorderLayout(6, 4));
	    input.add(labels, BorderLayout.WEST);
	    input.add(fields, BorderLayout.CENTER);
	    input.add(save, BorderLayout.SOUTH);
	    final Panel buttons = new Panel();
	    buttons.add(connect);
	    buttons.add(disconnect);
	    buttons.add(scan);
	    final Panel lower = new Panel(new BorderLayout(0, 4));
	    lower.add(input, BorderLayout.CENTER);
	    lower.add(buttons, BorderLayout.SOUTH);
	    f.add(label, BorderLayout.NORTH);
	    f.add(list, BorderLayout.CENTER);
	    f.add(lower, BorderLayout.SOUTH);
	} else {
	    f.add(label, BorderLayout.CENTER);
	}
	f.addWindowListener(new WindowAdapter() {
		public void windowClosing(WindowEvent e) {
		    close();
		}
	    });
	f.pack();
	final int height = wifi ? HEIGHT : LOW_HEIGHT;
	final Dimension s = Toolkit.getDefaultToolkit().getScreenSize();
	f.setBounds((s.width - WIDTH) / 2, (s.height - height) / 2, WIDTH, height);
	f.setResizable(false);
	f.show();
	frame = f;
	if (wifi) {
	    showNetworks(control.getNetworks());
	    control.scan();
	    list.requestFocus();
	}
    }

    private void close() {
	final Frame f = frame;
	frame = null;
	password.setText("");
	if (f != null)
	    f.dispose();
    }

    /** Shows each new status, and each new list of networks */
    public void run() {
	String last = null;
	while (true) {
	    last = status.waitForStatus(last);
	    if (frame != null) {
		label.setText(fill(wrap(last)));
		if (wifi)
		    showNetworks(status.getNetworks());
	    }
	}
    }

    /** Each line has the signal, a problem and the name, see NetworkControl.getNetworks() */
    private void showNetworks(String text) {
	if (text.equals(shownNetworks) && list.getItemCount() == names.length)
	    return; // keeps the place in the list
	shownNetworks = text;
	final StringTokenizer lines = new StringTokenizer(text, "\n");
	final int count = lines.countTokens();
	final String[] newNames = new String[count];
	final String[] newProblems = new String[count];
	final String[] items = new String[count];
	for (int i = 0; i < count; i++) {
	    final String line = lines.nextToken();
	    final int first = line.indexOf('\t');
	    final int second = line.indexOf('\t', first + 1);
	    newNames[i] = line.substring(second + 1);
	    newProblems[i] = line.substring(first + 1, second);
	    items[i] = bars(line.substring(0, first)) + "  " + newNames[i]
		+ (newProblems[i].length() == 0 ? "" : "  (not usable)");
	}
	list.removeAll();
	names = newNames;
	problems = newProblems;
	for (int i = 0; i < count; i++) {
	    list.add(items[i]);
	    if (newNames[i].equals(name.getText()))
		list.select(i);
	}
	if (count > 0)
	    list.makeVisible(0);
	list.repaint(); // the list does not do this by itself
    }

    /** @param signal in dBm, such as "-60" */
    private static String bars(String signal) {
	int value = 0;
	for (int i = 1; i < signal.length(); i++)
	    value = 10 * value + signal.charAt(i) - '0';
	final int n = value <= 55 ? 4 : value <= 67 ? 3 : value <= 78 ? 2 : 1;
	return "[" + "****".substring(0, n) + "    ".substring(0, 4 - n) + "]";
    }

    public void itemStateChanged(ItemEvent e) {
	final int i = list.getSelectedIndex();
	if (i >= 0 && i < names.length && !names[i].equals(name.getText())) {
	    name.setText(names[i]);
	    password.setText("");
	    password.requestFocus();
	}
    }

    public void actionPerformed(ActionEvent e) {
	final Object source = e.getSource();
	if (source == scan) {
	    control.scan();
	} else if (source == disconnect) {
	    control.disconnect();
	} else if (source == list) {
	    itemStateChanged(null);
	} else {
	    final String wanted = name.getText();
	    for (int i = 0; i < names.length; i++) {
		if (names[i].equals(wanted) && problems[i].length() > 0) {
		    MessageDialog.infoMessageDialog(TITLE, wrap("This network cannot be used: " + problems[i] + "."), "OK");
		    return;
		}
	    }
	    final String problem = control.connect(wanted, password.getText(), save.getState());
	    if (problem != null)
		MessageDialog.infoMessageDialog(TITLE, wrap("Not possible: " + problem + "."), "OK");
	}
    }

    private static String fill(String text) {
	final StringBuffer result = new StringBuffer(text);
	for (int n = new StringTokenizer(text, "\n").countTokens(); n < STATUS_LINES; n++)
	    result.append(" \n");
	return result.toString();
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
