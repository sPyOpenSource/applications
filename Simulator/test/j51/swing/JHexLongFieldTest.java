package j51.swing;

import org.junit.Test;
import static org.junit.Assert.*;

public class JHexLongFieldTest
{
    @Test
    public void testFormatsLongValueAsSixteenDigits()
    {
        JHexLongField field = new JHexLongField(16);
        field.setValue(0x01123456789ABCDEL);
        assertEquals("01123456789ABCDE", field.getText().trim());
    }

    @Test
    public void testFormatsLongValueAsEightDigits()
    {
        JHexLongField field = new JHexLongField(8);
        field.setValue(0x1234L);
        assertEquals("00001234", field.getText().trim());
    }
}
