
package j51.swing;

import jCPU.MCS51.CPU;
import jCPU.MCS51.MCS51Peripheral;
import jCPU.Peripheral;
import jCPU.iCPU;
import jCPU.x86.X86Core;
import jCPU.x86.X86VgaPeripheral;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JLabel;

/**
 *
 * @author xuyi
 */
public class JPeripheral extends J51Panel
{
	public JPeripheral()
	{
		super("Peripheral");
	}

        @Override
	public void setCpu(iCPU cpu)
	{
		super.setCpu(cpu);
		removeAll();
		GridBagConstraints g = new GridBagConstraints();
		g.gridx = 0; 
                g.gridy = 0;
                g.gridwidth = 1;
                g.gridheight = 1;
		// Rows stack from the top left; the filler added last takes the spare height.
		g.anchor = GridBagConstraints.NORTHWEST;
		g.fill = GridBagConstraints.HORIZONTAL;
		g.weightx = 1;

		if (cpu instanceof CPU mcs51)
		{
			for (int i = 0 ; i < mcs51.getPeripheralsCount() ; i++)
			{
				MCS51Peripheral p = mcs51.getPeripheralAt(i);
				
				if (p instanceof Component component)
				{
					add(component, g);
					g.gridy++;
				}
			}
		}
		else if (cpu instanceof jCPU.x86.CPU x86)
		{
			X86Core core = x86.getCore();
			Map<Integer, Peripheral> ports = core.getIoPorts();

			// Sort by port address for a stable display order
			List<Map.Entry<Integer, Peripheral>> sorted = new ArrayList<>(ports.entrySet());
			sorted.sort(Map.Entry.comparingByKey());

			int lastPort = -1;
			// A peripheral owns several ports: show its controls once.
			java.util.Set<Peripheral> shown = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
			for (Map.Entry<Integer, Peripheral> e : sorted)
			{
				int port = e.getKey();
				Peripheral p = e.getValue();

				// Group consecutive ports under a single label
				if (lastPort < 0 || port > lastPort + 1)
				{
					String name = p.getClass().getSimpleName();
					if (p instanceof X86VgaPeripheral)
					{
						name = "VGA";
					}
					else if (p instanceof jCPU.x86.X86UartPeripheral)
					{
						name = "UART COM1";
					}
					else if (p instanceof jCPU.x86.X86IdeController)
					{
						name = "IDE";
					}
					else if (p instanceof jCPU.x86.X86PicPeripheral)
					{
						name = port < 0xA0 ? "PIC (master)" : "PIC (slave)";
					}
					else if (p instanceof jCPU.x86.X86UhciController)
					{
						name = "USB UHCI";
					}
					add(new JLabel(String.format("Port 0x%03X: %s", port, name)), g);
					g.gridy++;
				}
				lastPort = port;
				if (!shown.add(p))
				{
					continue;
				}

				if (p instanceof Component component)
				{
					add(component, g);
					g.gridy++;
				}
				else if (p instanceof X86VgaPeripheral vga)
				{
					// The screen stays in its own window, which also takes the
					// keyboard and mouse: a component has only one parent, so
					// adding it here would leave that window empty.
					JButton show = new JButton("Show VGA window");
					show.addActionListener(ev -> vga.bringToFront());
					GridBagConstraints b = (GridBagConstraints) g.clone();
					b.fill = GridBagConstraints.NONE;    // a button as wide as its text
					add(show, b);
					g.gridy++;
				}
			}
		}

		g.weighty = 1;
		add(new JLabel(), g);
		revalidate();
		repaint();
	}
}
