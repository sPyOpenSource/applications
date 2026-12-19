/**
 * $Id: JAssembly.java 56 2010-06-24 20:06:35Z mviara $
 */

package j51.swing;

import java.awt.*;
import java.util.HashSet;
import java.util.Set;
import javax.swing.*;
import javax.swing.table.*;

import j51.util.Hex;
import j51.util.FastArray;
import jCPU.iCPU;

/**
 *
 * 8051 Simulator Assembler panel.
 *
 * @author Mario Viara
 * @version 1.01
 *
 * 1.01	Changed ArrayList() with FastArray().
 */
public class JAssembly extends J51Panel
{
	private final AbstractTableModel tm;
	private final JTable jt;
	private final Set<Integer> breakPoints = new HashSet<>();
	private FastArray pcs = new FastArray();
	private boolean completed = false;
	private int startAddress;
	
	class Renderer  extends DefaultTableCellRenderer
	{
                @Override
		public Component getTableCellRendererComponent(JTable table,
			Object value,
			boolean isSelected,
			boolean hasFocus,
			int row,
			int column)
		{
			super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
			Font font = getFont();

			font = new Font("Monospaced", font.getStyle(), font.getSize());
			setFont(font);

			return this;
		}
	};

	public JAssembly()
	{
		super("Assembler", false);

		tm = new AbstractTableModel()
		{
                        @Override
			public int getRowCount()
			{
				return completed ? pcs.size() : pcs.size() + 1;
			}

                        @Override
			public int getColumnCount()
			{
				return 3;
			}

                        @Override
			public Object getValueAt(int r, int c)
			{
				int pc;
				
				if (r >= pcs.size()){
					decode(-1, r);
				}
				
				if (r >= pcs.size())
					return null;
				pc = pc(r);
				switch (c){
					case	0:
						return breakPoints.contains(pc(r));
						
					case	1:
						return Hex.bin2dword(pc);
						
					case	2:
					{
						String d = safeDecodeAt(pc);
						return d.length() > 5 ? d.substring(5) : d;
					}
					default:
						return null;
				}
			}

                        @Override
			public String getColumnName(int c)
			{
				switch (c){
					case	0:
						return "";
					case	1:
						return "Addr";
					case	2:
						return "Code";
					default:
						return null;
				}
			}

                        @Override
			public Class getColumnClass(int c)
			{
				// fixed per column, so an empty table (no code loaded yet) still has a type
				return c == 0 ? Boolean.class : String.class;
			}

                        @Override
			public boolean isCellEditable(int rowIndex, int columnIndex)
			{
				return columnIndex == 0;
			}

                        @Override
			public void setValueAt(Object v,int r,int c)
			{
				Boolean b = (Boolean)v;
				int address = pc(r);
				if (b) {
					breakPoints.add(address);
				} else {
					breakPoints.remove(address);
				}
				cpu.setBreakPoint(address, b);
			}
		};


		jt = new JTable(tm);
		jt.setDefaultRenderer(String.class, new Renderer());
		JScrollPane sc = new JScrollPane(jt);
		sc.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS );
		sc.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_ALWAYS );

		GridBagConstraints g = new GridBagConstraints();
		g.gridx = 0;
                g.gridy = 0;
                g.gridwidth = 1;
                g.gridheight = 1;
		g.fill  = GridBagConstraints.BOTH;
		// Without weights GridBagLayout falls back to the scroll pane's
		// minimum size whenever its preferred size does not fit, which
		// collapses the table to a few pixels.  Let it fill the panel.
		g.weightx = 1;
		g.weighty = 1;
                g.insets = new Insets(1, 1, 1, 1);
		g.anchor = GridBagConstraints.CENTER;

		add(sc, g);
	}

	private int pc(int r)
	{
		return ((Integer)(pcs.get(r)));
	}
	
	private void decode(int maxPc, int maxRow)
	{
		int pc;
		int count = 0;
		if (pcs.size() == 0){
			pc = startAddress;
                } else {
			pc = pc(pcs.size() - 1);
			pc += safeLengthAt(pc);
		}
	
		int from = pcs.size();
		for (int i = 0; i < 1000; i++){
			if (!cpu.isCodeAt(pc)){
				completed = true;
				break;
			}
			if (maxRow >= 0 && pcs.size() > maxRow)
				break;
			if (maxPc >= 0 && pc > maxPc)
				break;
			count++;
			pcs.add(pc);
			// The x86 decoder does not implement every opcode; an unsupported
			// instruction must not abort the whole disassembly table. Advance by
			// a single byte and keep decoding so the rest of the window shows.
			pc += safeLengthAt(pc);
			tm.fireTableRowsInserted(pcs.size() - 1, pcs.size() - 1);
		}

		//System.out.println("Disassembly " + from + " count " + count + " completed " + completed + " maxpc " + maxPc + " maxrow " + maxRow);
	}
	
	private void createTable()
	{
		pcs.clear();
		completed = false;

		for(int i = 0; i < tm.getColumnCount(); i++) 
		{ 
			TableColumn c = jt.getColumnModel().getColumn(i);
			Component comp;
			switch (i)
			{
				default:
				case	2:
					comp = new JTextField(50);
					break;
				case	1:
					comp = new JTextField(8);
					break;
				case	0:
					comp = new JCheckBox();
					break;
			}
			Dimension dim = comp.getPreferredSize();
			c.setPreferredWidth(dim.width);
			//c.setMinWidth(dim.width);
			//c.setMaxWidth(dim.width);
			c.setResizable(false);
		}
		tm.fireTableDataChanged();
	}

        @Override
	public void setCpu(iCPU cpu)
	{
		super.setCpu(cpu);
		breakPoints.clear();
		createTable();
	}

	public void setStartAddress(int address)
	{
		startAddress = Math.max(0, address);
		breakPoints.clear();
		createTable();
		update(false);
	}

	String getFirstAddressText()
	{
		if (jt.getRowCount() == 0) {
			decode(-1, 0);
		}
		return (String) tm.getValueAt(0, 1);
	}

	boolean isBreakPointAt(int row)
	{
		return row >= 0 && row < pcs.size() && breakPoints.contains(pc(row));
	}

	void setBreakPointAt(int row, boolean value)
	{
		tm.setValueAt(value, row, 0);
	}

	private boolean containsPc(int address)
	{
		for (int i = 0; i < pcs.size(); i++){
			if (pc(i) == address){
				return true;
			}
		}
		return false;
	}

	/** Length of the instruction at {@code pc}, or 1 when the decoder cannot
	 *  decode it.  Never throws, so a single unsupported opcode cannot abort
	 *  the whole disassembly table. */
	private int safeLengthAt(int pc)
	{
		try {
			int len = cpu.getLengthAt(pc);
			return len > 0 ? len : 1;
		} catch (Throwable t) {
			return 1;
		}
	}

	/** Textual decode of the instruction at {@code pc}, or the raw hex bytes
	 *  when the decoder cannot decode it.  Never throws. */
	private String safeDecodeAt(int pc)
	{
		try {
			return cpu.getDecodeAt(pc);
		} catch (Throwable t) {
			return Hex.bin2dword(pc) + " ??";
		}
	}


        @Override
	public void update(boolean force)
	{
		if (force){
			breakPoints.clear();
			createTable();
                }
		int current = cpu.pc();
		// Decode a full page of disassembly (maxPc = -1: no PC cap) so the
		// table shows more than just the single current instruction.
		decode(-1, 1000);

		// If the PC left the decoded window (jumped backwards, or further than
		// the decode cap), rebuild the table starting at the new PC so the
		// selected row is always the live instruction.
		if (current >= 0 && !containsPc(current)) {
			startAddress = current;
			createTable();
			decode(-1, 1000);
		}

		int row = 0;
		for (int i = 0 ; i < pcs.size() ; i++){
			//System.out.println("Row "+i+" = "+Hex.bin2word(pc(i))+" Search "+Hex.bin2word(cpu.pc()));

			if (pc(i) >= current){
				row = i;
				break;
			}
		}

		// Guard against an empty disassembly table (e.g. no code loaded) so that
		// selecting/scrolling a row does not throw "Row index out of range".
		if (jt.getRowCount() > 0){
			if (row >= jt.getRowCount()){
				row = jt.getRowCount() - 1;
			}
			jt.clearSelection();
			jt.setRowSelectionInterval(row, row);
			scrollToRow(row);
		}
	}

	/* Rows kept visible above and below the current instruction. */
	private static final int SCROLL_MARGIN_ROWS = 3;

	/**
	 * Keep the row of the current PC on screen with a few rows of context
	 * around it.  When it is off screen it is placed a third of the way down,
	 * so the instructions that follow are visible too.  Before the table is
	 * laid out (no visible height yet) the scroll is retried after layout.
	 */
	private void scrollToRow(int row)
	{
		Rectangle visible = jt.getVisibleRect();
		if (visible.height <= 0) {
			if (jt.isShowing()) {
				SwingUtilities.invokeLater(() -> {
					if (jt.getVisibleRect().height > 0 && row < jt.getRowCount()) {
						scrollToRow(row);
					}
				});
			}
			return;
		}
		Rectangle cell = jt.getCellRect(row, 0, true);
		int rowHeight = Math.max(1, jt.getRowHeight());
		int margin = Math.min(SCROLL_MARGIN_ROWS, visible.height / rowHeight / 3) * rowHeight;
		if (cell.y - margin >= visible.y
				&& cell.y + cell.height + margin <= visible.y + visible.height) {
			return;                                 // already comfortably visible
		}
		int top = Math.max(0, cell.y - visible.height / 3);
		jt.scrollRectToVisible(new Rectangle(visible.x, top, visible.width, visible.height));
	}

        @Override
	public void setEmulation(boolean mode)
	{
		jt.setEnabled(!mode);
	}
}
