
package j51.swing;

import jCPU.MCS51.CPU;
import jCPU.iCPU;
import javax.swing.JComponent;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;

/**
 *
 * @author xuyi
 */
public class JCode extends JData
{
	private boolean followingPc;

	public JCode()
	{
		super("Code", 0, 0x10000);
	}

	@Override
	public void update(boolean force)
	{
		if (cpu != null) {
			int pc = cpu.pc();
			boolean visiblePc = pc >= 0 && pc < cpu.getCodeSize();
			if (visiblePc) {
				int visible = getVisibleByteCount();
				if (!followingPc && visible > 0
						&& (pc < getBaseAddress() || pc >= getBaseAddress() + visible)) {
					followingPc = true;
					try {
						moveAddress(pc & ~0xf);
					} finally {
						followingPc = false;
					}
				}

				int length = Math.max(1, Math.min(16, cpu.getLengthAt(pc)));
				setHighlight(pc, length);
			} else {
				setHighlight(-1, 0);
			}
		}

		super.update(force);
	}

        @Override
	public void setWideAddresses(boolean wide)
	{
		super.setWideAddresses(wide);
	}

        @Override
	public int getByte(int address)
	{
		if (cpu == null)
			return 0;

		return cpu.code(address);
	}

        @Override
	public void setCpu(iCPU cpu)
	{
		super.setCpu(cpu);
		setTop(cpu.getCodeSize());
	}
	
}

class Rect extends JComponent
{
	private Color color;
	private final Dimension size;

	Rect(Color color,int w,int h)
	{
		this.color = color;
		size = new Dimension(w,h);
		setPreferredSize(size);
	}

        @Override
	public void paintComponent(Graphics g)
	{
		g.setColor(color);
		g.fillRect(0,0,size.width,size.height);
	}

	public void setColor(Color color)
	{
		this.color = color;
		repaint();
	}

}
