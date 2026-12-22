package jx.wm.message;

public class WMessage
{
    //WMessage	m_cNext;
    //WMessage	m_cPrev;
	int		m_nCode;
	
	public static final int	PAINT 			= 0x01;
	public static final int KEY_DOWN 		= 0x02;
	public static final int KEY_UP   		= 0x03;
	public static final int WINDOW_FRAME_CHANGED 	= 0x04;
	public static final int WINDOW_ACTIVATED	= 0x05;
	public static final int MOUSE_DOWN		= 0x06;
	public static final int MOUSE_UP		= 0x07;
	public static final int MOUSE_MOVED		= 0x08;
	public static final int WINDOW_SHOW 	= 0x10;
	public static final int QUIT			= 0x20;
	public static final int REQUEST_CLOSE	= 0x40;
	/** To the task bar: the list of windows, a title or the active window changed */
	public static final int WINDOW_LIST_CHANGED	= 0x41;
	/** To the task bar: open the start menu */
	public static final int OPEN_START_MENU	= 0x42;
	
	public WMessage (int nCode)
	{
	    //	m_cNext = null;
	    //	m_cPrev = null;
		m_nCode = nCode;
	}
	public int getCode ()
	{
		return m_nCode;
	}
        @Override
	public String toString ()
	{
		return "MSG(" + m_nCode + ")";
	}
};
