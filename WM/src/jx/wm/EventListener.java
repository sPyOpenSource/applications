package jx.wm;

import jx.zero.*;

public class EventListener
{	
    WindowManager m_cWindowManager = null;

    public EventListener (WindowManager m_cWindowManager)
    {
            ; // Debug.out.println ("EventListener::EventListener()\n");
            this.m_cWindowManager = m_cWindowManager;
    }
    public void handleKeyUp (int nKeyCode)
    {
	try {
	    m_cWindowManager.handleKeyUp (nKeyCode);
	} catch (Throwable t) {
	    failed(t);
	}
    }
    public void handleKeyDown (int nKeyCode)
    {
	try {
	    m_cWindowManager.handleKeyDown (nKeyCode);
	} catch (Throwable t) {
	    failed(t);
	}
    }
    public void dispatchEvent (jx.wm.message.WMessage cEvent)
    {
            m_cWindowManager.postInputEvent (cEvent);
    }
    public void handleMouseDown (int nButton)
    {
	try {
	    m_cWindowManager.handleMouseDown (nButton);
	} catch (Throwable t) {
	    failed(t);
	}
    }
    public void handleMouseUp (int nButton)
    {
	try {
	    m_cWindowManager.handleMouseUp (nButton);
	} catch (Throwable t) {
	    failed(t);
	}
    }
    public void handleMouseMoved (int nDeltaX, int nDeltaY)
    {
	try {
	    m_cWindowManager.handleMouseMoved (nDeltaX, nDeltaY);
	} catch (Throwable t) {
	    failed(t);
	}
    }
    public void handleMousePosition (int nPosX, int nPosY)
    {
	try {
	    m_cWindowManager.handleMousePosition (nPosX, nPosY);
	} catch (Throwable t) {
	    failed(t);
	}
    }

    /** One event is lost, but the thread of the keyboard or mouse goes on. */
    private static void failed(Throwable t)
    {
	jx.zero.Debug.out.println("Input event failed: " + t);
    }
}
