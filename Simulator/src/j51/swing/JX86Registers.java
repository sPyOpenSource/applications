package j51.swing;

import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.swing.JLabel;
import javax.swing.JPanel;

import jCPU.iCPU;
import jCPU.x86.X86Core;

/**
 * Read-only x86 register display.
 *
 * <p>The panel follows the selected CPU: it shows 32-bit registers in
 * real/protected mode and 64-bit registers in long mode. It is intended to be
 * docked above the code/assembler area of the simulator window.
 */
public class JX86Registers extends J51Panel
{
	private final Map<String, JFixedField> field32 = new LinkedHashMap<>();
	private final Map<String, JFixedField> field64 = new LinkedHashMap<>();
	private final JPanel cards = new JPanel(new java.awt.CardLayout());
	private boolean longMode;

	public JX86Registers()
	{
		super("x86 Registers");

		cards.add(build32Card(), "32");
		cards.add(build64Card(), "64");

		GridBagConstraints g = new GridBagConstraints();
		g.gridx = 0;
		g.gridy = 0;
		g.gridwidth = 1;
		g.gridheight = 1;
		g.weightx = 1;
		g.weighty = 1;
		g.fill = GridBagConstraints.BOTH;
		g.insets = new Insets(1, 1, 1, 1);
		add(cards, g);
		showCard();
	}

	private JPanel build32Card()
	{
		JPanel panel = new JPanel(new java.awt.GridBagLayout());
		GridBagConstraints g = new GridBagConstraints();
		g.insets = new Insets(1, 2, 1, 2);
		g.anchor = GridBagConstraints.WEST;
		g.fill = GridBagConstraints.NONE;

		addPair(panel, g, 0, 0, "EAX", field32);
		addPair(panel, g, 1, 0, "EBX", field32);
		addPair(panel, g, 0, 1, "ECX", field32);
		addPair(panel, g, 1, 1, "EDX", field32);
		addPair(panel, g, 0, 2, "ESI", field32);
		addPair(panel, g, 1, 2, "EDI", field32);
		addPair(panel, g, 0, 3, "EBP", field32);
		addPair(panel, g, 1, 3, "ESP", field32);
		addPair(panel, g, 0, 4, "EIP", field32);
		addPair(panel, g, 1, 4, "EFLAGS", field32);

		return panel;
	}

	private JPanel build64Card()
	{
		JPanel panel = new JPanel(new java.awt.GridBagLayout());
		GridBagConstraints g = new GridBagConstraints();
		g.insets = new Insets(1, 2, 1, 2);
		g.anchor = GridBagConstraints.WEST;
		g.fill = GridBagConstraints.NONE;

		addPair64(panel, g, 0, 0, "RAX", field64);
		addPair64(panel, g, 1, 0, "RBX", field64);
		addPair64(panel, g, 0, 1, "RCX", field64);
		addPair64(panel, g, 1, 1, "RDX", field64);
		addPair64(panel, g, 0, 2, "RSI", field64);
		addPair64(panel, g, 1, 2, "RDI", field64);
		addPair64(panel, g, 0, 3, "RBP", field64);
		addPair64(panel, g, 1, 3, "RSP", field64);
		addPair64(panel, g, 0, 4, "R8", field64);
		addPair64(panel, g, 1, 4, "R9", field64);
		addPair64(panel, g, 0, 5, "R10", field64);
		addPair64(panel, g, 1, 5, "R11", field64);
		addPair64(panel, g, 0, 6, "R12", field64);
		addPair64(panel, g, 1, 6, "R13", field64);
		addPair64(panel, g, 0, 7, "R14", field64);
		addPair64(panel, g, 1, 7, "R15", field64);
		addPair64(panel, g, 0, 8, "RIP", field64);
		addPair64(panel, g, 1, 8, "RFLAGS", field64);

		return panel;
	}

	private void addPair(JPanel panel, GridBagConstraints g, int column, int row,
			String name, Map<String, JFixedField> fields)
	{
		JLabel label = new JLabel(name);
		JFixedField field = new JHexField(8);
		fields.put(name, field);

		g.gridx = column * 2;
		g.gridy = row;
		panel.add(label, g);
		g.gridx++;
		panel.add(field, g);
	}

	private void addPair64(JPanel panel, GridBagConstraints g, int column, int row,
			String name, Map<String, JFixedField> fields)
	{
		JLabel label = new JLabel(name);
		JFixedField field = new JHexLongField(16);
		fields.put(name, field);

		g.gridx = column * 2;
		g.gridy = row;
		panel.add(label, g);
		g.gridx++;
		panel.add(field, g);
	}

	@Override
	public void setCpu(iCPU cpu)
	{
		super.setCpu(cpu);
		update(true);
	}

	@Override
	public void update(boolean force)
	{
		if (!(cpu instanceof jCPU.x86.CPU x86)) {
			return;
		}

		X86Core core = x86.getCore();
		boolean isLong = x86.isLongMode();
		if (isLong != longMode) {
			longMode = isLong;
			showCard();
		}

		if (isLong) {
			set64("RAX", core.getReg64(X86Core.REG_RAX));
			set64("RBX", core.getReg64(X86Core.REG_RBX));
			set64("RCX", core.getReg64(X86Core.REG_RCX));
			set64("RDX", core.getReg64(X86Core.REG_RDX));
			set64("RSI", core.getReg64(X86Core.REG_RSI));
			set64("RDI", core.getReg64(X86Core.REG_RDI));
			set64("RBP", core.getReg64(X86Core.REG_RBP));
			set64("RSP", core.getReg64(X86Core.REG_RSP));
			set64("R8", core.getReg64(X86Core.REG_R8));
			set64("R9", core.getReg64(X86Core.REG_R9));
			set64("R10", core.getReg64(X86Core.REG_R10));
			set64("R11", core.getReg64(X86Core.REG_R11));
			set64("R12", core.getReg64(X86Core.REG_R12));
			set64("R13", core.getReg64(X86Core.REG_R13));
			set64("R14", core.getReg64(X86Core.REG_R14));
			set64("R15", core.getReg64(X86Core.REG_R15));
			set64("RIP", core.getPC64());
			set64("RFLAGS", core.getRflags64());
		} else {
			set32("EAX", core.getReg(X86Core.REG_EAX));
			set32("EBX", core.getReg(X86Core.REG_EBX));
			set32("ECX", core.getReg(X86Core.REG_ECX));
			set32("EDX", core.getReg(X86Core.REG_EDX));
			set32("ESI", core.getReg(X86Core.REG_ESI));
			set32("EDI", core.getReg(X86Core.REG_EDI));
			set32("EBP", core.getReg(X86Core.REG_EBP));
			set32("ESP", core.getReg(X86Core.REG_ESP));
			set32("EIP", core.getPC());
			set32("EFLAGS", core.getFlags());
		}
	}

	private void set32(String name, int value)
	{
		JFixedField field = field32.get(name);
		if (field instanceof JHexField hex) {
			hex.setValue(value);
		}
	}

	private void set64(String name, long value)
	{
		JFixedField field = field64.get(name);
		if (field instanceof JHexLongField hex) {
			hex.setValue(value);
		}
	}

	private void showCard()
	{
		((java.awt.CardLayout) cards.getLayout()).show(cards, longMode ? "64" : "32");
		cards.revalidate();
		cards.repaint();
	}

	/** Test hook: the displayed text for a named register field. */
	String registerText(String name)
	{
		JFixedField field = longMode ? field64.get(name) : field32.get(name);
		return field == null ? null : field.getText().trim();
	}
}
