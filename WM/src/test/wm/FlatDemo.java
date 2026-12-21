package test.wm;

import java.awt.*;
import java.awt.event.*;

/**
 * AWT regression demo: shows every control the JX AWT peers implement and
 * prints its events ("FD action ...", "FD item ..."). To run it, set
 * StartClass = test/wm/FlatDemo in the [Component AWTTest] section of boot.rc.
 * java.awt.Button is written out because test.wm has a Button class of its own.
 */
public class FlatDemo {
    public static void main(String[] args) {
        try {
            Frame f = new Frame("AWT controls");
            MenuBar mb = new MenuBar();
            Menu file = new Menu("File");
            MenuItem open = new MenuItem("Open");
            open.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) { System.out.println("FD action Open"); }
            });
            file.add(open);
            file.addSeparator();
            file.add(new CheckboxMenuItem("Word wrap", true));
            mb.add(file);
            mb.add(new Menu("Edit"));
            f.setMenuBar(mb);

            Panel p = new Panel(new GridLayout(0, 2, 8, 8));
            java.awt.Button ok = new java.awt.Button("OK");
            ok.addActionListener(new ActionListener() {
                public void actionPerformed(ActionEvent e) { System.out.println("FD action " + e.getActionCommand()); }
            });
            p.add(ok);
            java.awt.Button dis = new java.awt.Button("Disabled");
            dis.setEnabled(false);
            p.add(dis);
            ItemListener items = new ItemListener() {
                public void itemStateChanged(ItemEvent e) {
                    System.out.println("FD item " + e.getItem() + " " + (e.getStateChange() == ItemEvent.SELECTED ? "selected" : "deselected"));
                }
            };
            Checkbox c1 = new Checkbox("Checked", true);
            Checkbox c2 = new Checkbox("Unchecked", false);
            c1.addItemListener(items);
            c2.addItemListener(items);
            p.add(c1);
            p.add(c2);
            CheckboxGroup g = new CheckboxGroup();
            Checkbox r1 = new Checkbox("Radio on", g, true);
            Checkbox r2 = new Checkbox("Radio off", g, false);
            r1.addItemListener(items);
            r2.addItemListener(items);
            p.add(r1);
            p.add(r2);
            Choice ch = new Choice();
            ch.add("First choice");
            ch.add("Second choice");
            ch.addItemListener(items);
            p.add(ch);
            p.add(new TextField("Text field"));
            List l = new List(4);
            for (int i = 1; i <= 6; i++) l.add("Item " + i);
            l.addItemListener(items);
            p.add(l);
            p.add(new Scrollbar(Scrollbar.HORIZONTAL, 30, 20, 0, 100));
            f.add(p);
            f.setSize(380, 380);
            f.setLocation(120, 140);
            f.show();
            System.out.println("FlatDemo shown, insets " + f.getInsets());
        } catch (Throwable t) {
            System.out.println("FlatDemo: " + t);
            t.printStackTrace();
        }
    }
}
