package j51.swing;

import java.util.Locale;

/**
 * Read-only fixed-width hexadecimal field for values wider than 32 bits.
 *
 * <p>Used by the x86 register panel for 64-bit general-purpose registers in
 * long mode. Install it in the same way as {@link JHexField}, but set values
 * with {@link #setValue(long)}.
 */
public class JHexLongField extends JFixedField
{
	public JHexLongField(int len)
	{
		this(len, false);
	}

	public JHexLongField(int len, boolean bold)
	{
		super(len, bold);
		setHorizontalAlignment(RIGHT);
		setValue(0);
	}

	public void setValue(long value)
	{
		super.setText(String.format(Locale.ROOT, "%0" + len + "X", value));
	}
}
