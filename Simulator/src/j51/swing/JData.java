
package j51.swing;

import j51.util.Hex;
import java.awt.CardLayout;
import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 *
 * @author xuyi
 */
public abstract class JData extends J51Panel
{
    
	private int top, bottom, base, row;
	private boolean wideAddresses;
	protected JHexByte bytes[] = new JHexByte[16 * 16];
	private final JLabel address[] = new JLabel[16];
	private JHexField add;
	private JHexField addWord, addDword;
	private JPanel addPanel;
	private boolean scrollable = false;
	private JHexField jtop;
	private JHexField jtopWord, jtopDword;
	private JPanel jtopPanel;
	
	JData(String title, int _bottom, int _top)
	{
		super(title, false);
		
		this.top = _top;
		this.bottom =  _bottom;
		
		for (int i = 0 ; i < 256 ; i++){
			bytes[i] = new JHexByte();
			bytes[i].setToolTipText(Hex.bin2byte(i));
		}
		
		GridBagConstraints g = new GridBagConstraints();
		g.gridx = 0;g.gridy = 0;g.gridwidth = 1;g.gridheight = 1;
		g.fill  = GridBagConstraints.NONE;g.insets = new Insets(1,1,1,1);
		g.anchor = GridBagConstraints.WEST;

		row = (top - bottom) / 16;
		if (row > 16)
		{
			scrollable = true;
			row = 16;

			addPanel = new JPanel(new CardLayout());
			addWord = new JHexWord(true);
			addDword = new JHexField(8, true);
			addPanel.add(addWord, "word");
			addPanel.add(addDword, "dword");
			add = addWord;
			showAddressField();

			ActionListener baseChanged = (ActionEvent e) -> {
				try {
					int address1 = ((JHexField) e.getSource()).getValue();
					if (address1 < bottom) {
						address1 = bottom;
					}
					if (address1 > top - 256) {
						address1 = top - 256;
					}
					setAddress(address1);
				} catch (Exception ex) {
				}
			};
			addWord.addActionListener(baseChanged);
			addDword.addActionListener(baseChanged);

			add(new JLabel("Base"),g);
			g.gridx++;g.gridwidth = 3;
			add(addPanel,g);
			g.gridx += 3;
			add(new JLabel("Bottom"),g);
			g.gridx += 3;
			add(new JHexWord(bottom,true),g);
			g.gridx += 3;
			add(new JLabel("Top"),g);
			g.gridx += 3;
			jtopPanel = new JPanel(new CardLayout());
			jtopWord = new JHexWord(top - 1, true);
			jtopDword = new JHexField(8, true);
			jtopDword.setValue(top - 1);
			jtopPanel.add(jtopWord, "word");
			jtopPanel.add(jtopDword, "dword");
			jtop = jtopWord;
			showTopField();
			add(jtopPanel,g);

			g.gridy++;
		} else {
			add = null;
			addPanel = null;
			jtop = null;
			jtopPanel = null;
		}

		g.gridx = 0;
		g.gridwidth = 1;
		for (int i = 0 ; i < 16 ; i++)
		{
			g.gridx++;
			JLabel l = new JLabel(Hex.bin2byte(i));
			JFactory.setBox(l);
			add(l,g);
			address[i] = new JLabel(Hex.bin2word(i*16));
			
			JFactory.setBox(address[i]);

		}
		
		g.gridy++;
		
		for (int i = 0; i < row; i++)
		{
			g.gridx = 0;
			add(address[i],g);
			for (int j = 0; j < 16; j ++)
			{
				g.gridx++;
				add(bytes[i * 16 + j], g);
			}
			g.gridy++;
		}

		setAddress(bottom);
	}

	private void showAddressField()
	{
		if (addPanel == null) {
			return;
		}
		CardLayout layout = (CardLayout) addPanel.getLayout();
		layout.show(addPanel, wideAddresses ? "dword" : "word");
		add = wideAddresses ? addDword : addWord;
	}

	private void showTopField()
	{
		if (jtopPanel == null) {
			return;
		}
		CardLayout layout = (CardLayout) jtopPanel.getLayout();
		layout.show(jtopPanel, wideAddresses ? "dword" : "word");
		jtop = wideAddresses ? jtopDword : jtopWord;
	}

	public void setWideAddresses(boolean wide)
	{
		if (wideAddresses == wide) {
			return;
		}
		wideAddresses = wide;
		if (addPanel != null) {
			showAddressField();
			add.setValue(base);
		}
		if (jtopPanel != null) {
			showTopField();
			jtop.setValue(Math.max(0, top - 1));
		}
		setAddress(base);
	}

	String getAddressLabelText(int row)
	{
		return address[row].getText();
	}

	int getBaseFieldLength()
	{
		return add == null ? 0 : add.len;
	}

        @Override
	public void setEmulation(boolean mode)
	{
		if (add != null)
			add.setEditable(!mode);
	}

	public void setAddress(int base)
	{
		this.base = base;
		for (int i = 0; i < row; i++){
			address[i].setText(wideAddresses
					? Hex.bin2dword(base + 16 * i)
					: Hex.bin2word(base + 16 * i));
		}

		update(false);
	}

        @Override
	public void update(boolean force)
	{
		for (int i = 0 ; i < row ; i++){
			for (int j = 0 ; j < 16 ; j++){
				bytes[i * 16 + j].setValue(getByte(base + i * 16 + j));
                        }
                }
	}

	public void setTop(int top)
	{
		this.top = top;
		if (jtop != null) {
			jtop.setValue(Math.max(0, top - 1));
		}
	}
	
	abstract public int getByte(int address);
	
}
