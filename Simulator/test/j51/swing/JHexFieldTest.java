package j51.swing;

import org.junit.Test;
import static org.junit.Assert.*;

public class JHexFieldTest
{
    @Test
    public void testEightDigitFieldRoundTrips() throws Exception
    {
        JHexField field = new JHexField(8, true);
        field.setValue(0x01120000);
        assertEquals("01120000", field.getText());
        assertEquals(0x01120000, field.getValue());
    }

    @Test
    public void testFourDigitFieldStillWorks() throws Exception
    {
        JHexField field = new JHexField(4, false);
        field.setValue(0x7C00);
        assertEquals("7C00", field.getText());
        assertEquals(0x7C00, field.getValue());
    }
}
