package j51.swing;

import org.junit.Test;
import static org.junit.Assert.*;

public class JCodeWideAddressTest
{
    @Test
    public void testWideModeUsesEightDigitAddresses()
    {
        JCode code = new JCode();
        code.setWideAddresses(true);
        code.setAddress(0x01120000);

        assertEquals("01120000", code.getAddressLabelText(0));
        assertEquals("01120010", code.getAddressLabelText(1));
        assertEquals(8, code.getBaseFieldLength());
    }

    @Test
    public void testDefaultModeStillUsesWordAddresses()
    {
        JCode code = new JCode();
        code.setAddress(0x7C00);

        assertEquals("7C00", code.getAddressLabelText(0));
        assertEquals(4, code.getBaseFieldLength());
    }
}
