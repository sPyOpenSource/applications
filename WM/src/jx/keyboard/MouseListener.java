package jx.keyboard;

import jx.zero.*;
import jx.wm.EventListener;
import jx.wm.WindowManager;

public class MouseListener extends EventListener implements Runnable
{
    KeyboardImpl m_cKeyboard = null;
    Thread m_cThread;
    int m_nLastButtons = 0; 
    int	m_nButtons = 0;
    boolean absoluteMode = false;
    
    final boolean debug = false; 
    
    public MouseListener (WindowManager wm, KeyboardImpl m_cKeyboard)
    {
	super(wm);
	this.m_cKeyboard = m_cKeyboard;
	if (m_cKeyboard == null) throw new Error("NO KEYBOARD");
	; // Debug.out.println ("MouseListener::MouseListener()");
	m_cThread = new Thread (this, "MouseListener");
	m_cThread.start();
    }
    
    @Override
    public void run()
    {
        int nIndex = 0;
        byte anBuf[] = {0,0,0,0};

        ; // Debug.out.println("starting to listen to mouse");
        if (!m_cKeyboard.openAux())
            return;
        absoluteMode = m_cKeyboard.isAbsolutePointer();

        while (true)
        {
            int nByte = m_cKeyboard.readAux();

            while (nByte != -1)
                {
                    nByte &= 0xff;
                    if (nIndex == 0)
                    {
                        if ((nByte & 0x08) == 0)
                            {
                                nByte = m_cKeyboard.readAuxUnblocked();
                                continue;							// Out of sync.
                            }
                    }
                    anBuf[nIndex++] = (byte)nByte;
                    if (nIndex >= 3)
                    {
                        int x = anBuf[1] & 0xff;
                        int y = anBuf[2] & 0xff;
                        int nButtons = 0;
                        if ((anBuf[0] & 0x01) != 0)
                        {
                            nButtons |= 0x01;
                        }
                        if ((anBuf[0] & 0x02) != 0)
                        {
                            nButtons |= 0x02;
                        }
                        if (absoluteMode)
                        {
                            // Bits 4-5 of the first byte carry X bits 8-9,
                            // bits 6-7 carry Y bits 8-9; no Y inversion.
                            x |= (anBuf[0] & 0x30) << 4;
                            y |= (anBuf[0] & 0xc0) << 2;
                            dispatchPosition (x, y, nButtons);
                        } else {
                            if ((anBuf[0] & 0x10) != 0)
                            {
                                x |= 0xffffff00;
                            }
                            if ((anBuf[0] & 0x20) != 0)
                            {
                                y |= 0xffffff00;
                            }
                            dispatchEvent (x, -y, nButtons);
                        }
                        nIndex = 0;
                    }
                    nByte = m_cKeyboard.readAuxUnblocked();
                }
            Thread.yield();
        }
        //		if (m_cKeyboard != null)
        //			m_cKeyboard.releaseAux ();
    }
    
    void dispatchEvent(int nDeltaX, int nDeltaY, int nButtons)
	{
	    if (debug) Debug.out.println ("MouseListener.dispatchEvent()");
	    dispatchButtons (nButtons);
	    if (nDeltaX != 0 || nDeltaY != 0)
            {
                handleMouseMoved(nDeltaX, nDeltaY);
            }
	}

    void dispatchPosition(int nPosX, int nPosY, int nButtons)
	{
	    dispatchButtons (nButtons);
	    handleMousePosition (nPosX, nPosY);
	}

    private void dispatchButtons(int nButtons)
	{
	    int nButtonFlg = nButtons ^ m_nLastButtons;
	    m_nLastButtons = nButtons;
	    if (nButtonFlg == 0)
		return;
	    if ((nButtonFlg & 0x01) != 0)
            {
                if ((nButtons & 0x01) != 0)
                {
                    m_nButtons |= 1;
                    handleMouseDown (1);
                } else {
                    m_nButtons &= ~1;
                    handleMouseUp (1);
                }
            }
	    if ((nButtonFlg & 0x02) != 0)
            {
                if ((nButtons & 0x02) != 0)
                {
                    m_nButtons |= 2;
                    handleMouseDown (2);
                } else {
                    m_nButtons &= ~2;
                    handleMouseUp (2);
                }
            }
	}
}
