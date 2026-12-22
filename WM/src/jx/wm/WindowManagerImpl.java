package jx.wm;

import jx.zero.*;
import jx.devices.*;
import jx.devices.fb.*;
import jx.sound.SoundSystem;
import jx.sound.SystemSounds;
import jx.wm.message.*;

public class WindowManagerImpl implements WindowManager
{
    Naming		m_cNaming;
    WDisplay	m_cDisplay = null;
    Keymap		m_cKeymap  = new Keymap();
    Keycode		m_eRawCode = new Keycode();
    Keycode		m_eKeyCode = new Keycode();
    Qualifiers 	m_eQual    = new Qualifiers();

    // raw key codes, see std.keymap
    private static final int RAW_ESCAPE = 0x01;
    private static final int RAW_F4 = 0x05;
    private static final int RAW_TAB = 0x26;
    private static final int RAW_LALT = 0x5d;
    private static final int RAW_LEFT_LOGO = 0x66;
    private static final int RAW_RIGHT_LOGO = 0x67;
    /** The key of a shortcut, until it is released; 0 if none */
    private int m_nSwallowedKey = 0;
    /** A shortcut with Alt was used while Alt is held */
    private boolean m_bAltUsed = false;

    int nPlugins = 0;
    int maxPlugins = 5;
    HotkeyPlugin[] plugins = new HotkeyPlugin[maxPlugins];
    int [] hotkeys = new int[maxPlugins];

	void testBitBlt()
	{
		PixelRect cOld[] = new PixelRect[1];
		PixelRect cNew[] = new PixelRect[1];
		WBitmap cScreen = m_cDisplay.getScreenBitmap();
		Clock clock = (Clock)m_cNaming.lookup("Clock");
		int nWidth = 400;
		int nHeight = 350;
		int nLoops = 100;
		int nBpp = 2;
	
		CycleTime starttimec = new CycleTime();
		CycleTime endtimec = new CycleTime();
		CycleTime diff = new CycleTime();
		
		cOld[0] = new PixelRect();
		cNew[0] = new PixelRect();
		
		clock.getCycles(starttimec);
		for (int i = 0; i < 100; i++)
		{
			cOld[0].setTo (0 + i, 50 + i, 400 + i, 350 + i);
			cNew[0].setTo (1 + i, 51 + i, 401 + i, 351 + i);
			cScreen.bitBlt (cOld, cNew, 1);	
		}
		clock.getCycles(endtimec);
		clock.subtract(diff, endtimec, starttimec);
		int time =  clock.toMilliSec(diff);
		int nSize = nWidth * nHeight * nBpp * nLoops;
		int nThroughput = nSize / (time * 1000);
		Debug.out.println ("testBitBlt() copied " + nSize + " Bytes, " + time + " milliseconds, " + nThroughput + " MB/s"); 
	}
	
	public WindowManagerImpl(String [] args)
	{
	    String wmName = args[0];
	    String fbName = args[1];
	    Naming cNaming = InitialNaming.getInitialNaming();
	    WDisplay cDisplay;
		m_cNaming = cNaming;
		Debug.out.print ("Starting window manager...\n");

		BootFS cBootFS = (BootFS)cNaming.lookup ("BootFS");
		if (cBootFS == null)
		{
			Debug.out.println ("unable to find BootFS");
			return;
		}
		ReadOnlyMemory cStdKeymap = cBootFS.getFile ("std.keymap");
		if (cStdKeymap == null)
		{
			Debug.out.println ("unable to load standard keymap");
			return;
		}
		setKeymap(cStdKeymap);

		FramebufferDevice fb = (FramebufferDevice)cNaming.lookup(fbName);
		if (fb == null) {
		    ; // Debug.out.println("FB portal not found; initializing emulated framebuffer.");
		    try {
			// a driver for the graphics hardware, else the frame buffer from GRUB
			Device[] devices = new jx.devices.fb.intel.IntelFBFinder().find(cNaming);
			if (devices == null) {
			    DeviceFinder finder = (DeviceFinder)Class.forName("jx.devices.fb.emulation.EmulFBFinder").newInstance();
			    devices = finder.find(cNaming);
			}
			if (devices != null && devices.length > 0 && devices[0] instanceof FramebufferDevice) {
			    fb = (FramebufferDevice)devices[0];
			    cNaming.registerPortal(fb, fbName);
			}
		    } catch (Exception e) {
			Debug.out.println("Unable to initialize emulated framebuffer: " + e);
		    }
		}
		if (fb == null) {
		    Debug.out.println("unable to find framebuffer " + fbName);
		    return;
		}
		cDisplay = new WDisplay(fb);
		
		WWindowImpl.setDisplay(cDisplay);
	
		WFont.scanFonts();

		cDisplay.startUpdate();
		PixelRect cFrame = new PixelRect(cDisplay.getScreenBitmap().getBounds());
		WView cTopView = new WView(cDisplay.getScreenBitmap(), "desktop", cFrame);
		WView.setTopView(cTopView);
		cTopView.setEraseColor(64, 64, 64);
		cTopView.setBgColor(64, 64, 64);
		cTopView.invalidate();	
		cTopView.updateRegions(true);				
		cDisplay.initMouseSprite();
		cDisplay.endUpdate ();

		Debug.out.println("Window manager is now ready to accept requests.");
		m_cDisplay = cDisplay;

	    cNaming.registerPortal(this, wmName);
	}
	public void setKeymap(ReadOnlyMemory cKeymap)
	{
            m_cKeymap.m_nCapsLock 		= cKeymap.get32 (0);
            m_cKeymap.m_nScrollLock		= cKeymap.get32 (1);
            m_cKeymap.m_nNumLock		= cKeymap.get32 (2);
	    m_cKeymap.m_nLShift			= cKeymap.get32 (3);
            m_cKeymap.m_nRShift			= cKeymap.get32 (4);
	    m_cKeymap.m_nLCommand		= cKeymap.get32 (5);
    	m_cKeymap.m_nRCommand		= cKeymap.get32 (6);
    	m_cKeymap.m_nLControl		= cKeymap.get32 (7);
    	m_cKeymap.m_nRControl		= cKeymap.get32 (8);
    	m_cKeymap.m_nLOption		= cKeymap.get32 (9);
    	m_cKeymap.m_nROption		= cKeymap.get32 (10);
    	m_cKeymap.m_nMenu			= cKeymap.get32 (11);
    	m_cKeymap.m_nLockSetting	= cKeymap.get32 (12);
		int nIndex = 13;
		for (int nChar = 0; nChar < 128; nChar++)
		{
			for (int nTable = 0; nTable < 9; nTable++)
				m_cKeymap.m_anMap[nChar][nTable] = cKeymap.get32 (nIndex++);
		}			
	}
        
    @Override
    public WWindowInterface createWindow (String cName, PixelRect cFrame, WindowFlags nFlags)
    {
        while (m_cDisplay == null)
            Thread.yield();
        // Debug.out.println ("WindowManager::createWindow()");
        WWindowImpl cWnd = new WWindowImpl (cName, cFrame, nFlags, m_cDisplay);
        return (WWindowInterface)cWnd;
    }
    @Override
    public void postInputEvent (jx.wm.message.WMessage cEvent)
    {
            Debug.out.println ("WindowManager.postInputEvent(" + cEvent + ")");
            switch (cEvent.getCode())
            {
                    case WMessage.KEY_DOWN:
                            WWindowImpl.KeyDown ((WKeyDownMessage)cEvent);
                            break;
                    case WMessage.KEY_UP:
                            WWindowImpl.KeyUp ((WKeyUpMessage)cEvent);
                            break;
            }
    }
    @Override
    public void handleKeyUp (int nKeyCode)
    {
        setQualifiers (nKeyCode|0x80);
        if (nKeyCode == m_nSwallowedKey)
        {
            // the window did not get the key press either
            m_nSwallowedKey = 0;
            return;
        }
        if (nKeyCode == RAW_LALT && m_bAltUsed)
        {
            // a lone Alt opens the menu bar, but this one belonged to a shortcut
            m_bAltUsed = false;
            return;
        }
        m_eRawCode.setValue (nKeyCode);		
        m_eKeyCode.setValue (convertKeyCode (nKeyCode, m_eQual));
        if (m_cDisplay != null)
            WWindowImpl.handleKeyUp (m_eKeyCode, m_eRawCode, m_eQual);
    }
    @Override
    public void handleKeyDown (int nKeyCode)
    {
        //Debug.out.println("CODE:"+nKeyCode);
        for (int i=0; i<nPlugins; i++) {
            if (nKeyCode == hotkeys[i]) {
                final int n = i;
                new Thread() {
                        @Override
                        public void run() {
                            plugins[n].keyPressed();
                        }
                    }.start();
            }
        }
        setQualifiers (nKeyCode);
        if (m_cDisplay != null && handleShortcut (nKeyCode))
        {
            m_nSwallowedKey = nKeyCode;
            return;
        }
        m_eRawCode.setValue (nKeyCode);		
        m_eKeyCode.setValue (convertKeyCode (nKeyCode, m_eQual));
        if (m_cDisplay != null)
            WWindowImpl.handleKeyDown (m_eKeyCode, m_eRawCode, m_eQual);

    }
    /**
     * The shortcuts of the desktop: Alt+Tab and Alt+Shift+Tab switch windows, Alt+F4 closes one,
     * Ctrl+Esc and the logo key open the start menu.
     */
    private boolean handleShortcut (int nKeyCode)
    {
        final boolean bAlt = (m_eQual.value & Qualifiers.LALT) != 0;
        switch (nKeyCode)
        {
            case RAW_LALT:
                m_bAltUsed = false;
                return false;
            case RAW_TAB:
                if (!bAlt)
                    return false;
                m_bAltUsed = true;
                WWindowImpl.switchWindow ((m_eQual.value & Qualifiers.SHIFT) != 0);
                return true;
            case RAW_F4:
                if (!bAlt)
                    return false;
                m_bAltUsed = true;
                WWindowImpl.closeActiveWindow ();
                return true;
            case RAW_ESCAPE:
                if ((m_eQual.value & Qualifiers.CTRL) == 0)
                    return false;
                WWindowImpl.openStartMenu ();
                return true;
            case RAW_LEFT_LOGO:
            case RAW_RIGHT_LOGO:
                WWindowImpl.openStartMenu ();
                return true;
            default:
                return false;
        }
    }
    @Override
    public int[] getWindowIds()
    {
        return WWindowImpl.getWindowIds();
    }
    @Override
    public String getWindowTitle(int id)
    {
        final WWindowImpl cWnd = WWindowImpl.findWindow (id);
        return cWnd == null ? null : cWnd.m_cTitle;
    }
    @Override
    public int getActiveWindowId()
    {
        return WWindowImpl.getActiveWindowId();
    }
    @Override
    public void selectWindow(int id)
    {
        WWindowImpl.selectWindow (id);
    }
    @Override
    public void handleMouseDown (int nButton)
    {
        //Debug.out.println ("handleMouseDown (" + nButton + ")");
        SystemSounds.play (SoundSystem.CLICK);
        if (m_cDisplay != null)
            WWindowImpl.handleMouseDown (nButton);
    }
    @Override
    public void handleMouseUp (int nButton)
    {
        if (m_cDisplay != null)
            WWindowImpl.handleMouseUp (nButton);
    }
    @Override
    public void handleMouseMoved (int nDeltaX, int nDeltaY)
    {
        if (m_cDisplay != null)
            WWindowImpl.handleMouseMoved (nDeltaX, nDeltaY);
    }
    @Override
    public void handleMousePosition (int nPosX, int nPosY)
    {
        if (m_cDisplay != null)
            WWindowImpl.handleMousePosition (nPosX, nPosY);
    }
    @Override
    public int getDisplayWidth() {
	return m_cDisplay.getWidth();
    }

    @Override
    public int getDisplayHeight() {
	return m_cDisplay.getHeight();
    }

    @Override
    public void registerHotkeyPlugin(HotkeyPlugin plugin, int keycode) throws TooManyPluginsException {
		if (nPlugins == maxPlugins) throw new TooManyPluginsException();
		plugins[nPlugins] = plugin;
		hotkeys[nPlugins] = keycode;
		nPlugins++;
    }

	void setQualifiers (int nKeyCode)
	{
		switch (nKeyCode)
		{
		case 0x4b:
			m_eQual.value |= Qualifiers.LSHIFT;
			break;
		case 0x4b | 0x80:
			m_eQual.value &= ~Qualifiers.LSHIFT;
			break;
			
		case 0x56:
			m_eQual.value |= Qualifiers.RSHIFT;
			break;
		case 0x56 | 0x80:
			m_eQual.value &= ~Qualifiers.RSHIFT;
			break;

		case 0x5c:
			m_eQual.value |= Qualifiers.LCTRL;
			break;
		case 0x5c | 0x80:
			m_eQual.value &= ~Qualifiers.LCTRL;
			break;

		case 0x60:
			m_eQual.value |= Qualifiers.RCTRL;
			break;
		case 0x60 | 0x80:
			m_eQual.value &= ~Qualifiers.RCTRL;
			break;

		case 0x5d:
			m_eQual.value |= Qualifiers.LALT;
			break;
		case 0x5d | 0x80:
			m_eQual.value &= ~Qualifiers.LALT;
			break;

		case 0x5f:
			m_eQual.value |= Qualifiers.RALT;
			break;
		case 0x5f | 0x80:
			m_eQual.value &= ~Qualifiers.RALT;
			break;
		}
	}
	int convertKeyCode (int nRawKey, Qualifiers nQual)
	{
		int nTable = 0;
		int nQ = 0;

		if (nRawKey < 0 || nRawKey >= 128)
			return 0;

		if ((nQual.value & Qualifiers.SHIFT) != 0)
			nQ |= 0x01;
		if ((nQual.value & Qualifiers.CTRL) != 0)
			nQ |= 0x02;
		if ((nQual.value & Qualifiers.ALT) != 0)
			nQ |= 0x04;

		switch (nQ)
		{
		case 0x0:
			nTable = 0;
			break;
		case 0x1:
			nTable = 1;
			break;
		case 0x2:
			nTable = 2;
			break;
		case 0x3:
			nTable = 6;
			break;
		case 0x4:
			nTable = 3;
			break;
		case 0x5:
			nTable = 4;
			break;
		case 0x6:
			nTable = 7;
			break;
		case 0x7:
			nTable = 8;
			break;
		}
		return m_cKeymap.m_anMap[nRawKey][nTable];
	}	

	public static void main(String [] args)
	{
		new WindowManagerImpl(args);
	}
}
