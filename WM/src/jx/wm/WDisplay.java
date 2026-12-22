package jx.wm;

import jx.zero.*;
import jx.devices.*;
import jx.devices.fb.*;
import jx.awt.JXImage;
import jx.awt.image.JXImageLoader;

class WDisplay
{
    FramebufferDevice 	m_cDisplayDriver;
    WBitmap		m_cScreen;
    WSprite		m_cMouseSprite = null;
    /** The hardware shows the mouse pointer; there is no m_cMouseSprite then */
    private HardwareCursor	m_cHardwareCursor = null;
    PixelPoint		m_cMousePos = new PixelPoint (0, 0);
	
    int nWidth;
    int nHeight;
	
	public WDisplay (FramebufferDevice fb)
	{
	    m_cDisplayDriver = fb;
	    DeviceConfigurationTemplate[] cModes = m_cDisplayDriver.getSupportedConfigurations();
	    m_cScreen = null;
	    if (cModes == null)
		throw new Error ("WDisplay::WDisplay() unable to find a appropriate video mode!");
	    FramebufferConfigurationTemplate cMode = (FramebufferConfigurationTemplate)cModes[0];
	    if (cMode == null)
		throw new Error ("WDisplay::WDisplay() unable to find a appropriate video mode!");
	    
	    setMode (cMode.xresolution, cMode.yresolution, new ColorSpace (cMode.colorSpace));
	    /*PixelColor.setCMAP (s_acCMAP);*/
	}
	public void initMouseSprite ()
	{		
		WBitmap cBitmap = null;
		// load the mouse pointer image from the boot file system. Transparent pixels
		// of the PNG file, and the white ones of the PPM file, are pure white in the
		// bitmap, which is RGB16 0xFFFF = TRANSPARENT_RGB15 and is skipped by DM_OVER.
		cBitmap = loadMouseImage ("mouse.png");
		if (cBitmap == null)
			cBitmap = loadMouseImage ("mouse.ppm");
		if (cBitmap == null)
		{
			// fallback: hard-coded 8x8 arrow
			cBitmap = WBitmap.createWBitmap (8, 8, ColorSpace.CMAP8);
			for (int y = 0; y < 8; y++)
			{
				for (int x = 0; x < 8; x++)
					cBitmap.set8 (y * cBitmap.bytesPerLine () + x, s_anMouseShape[y * 8 + x]);
			}
		}

		// Ensure the cursor bitmap matches the screen's color space.  Cross-color-space
		// drawBitmap is not implemented (e.g. RGB16 source on CMAP8 target throws
		// "not impl." and is silently caught), so the cursor would never appear.
		if (cBitmap.getColorSpace().getValue() != m_cScreen.getColorSpace().getValue())
		{
			cBitmap = convertToScreenColorSpace(cBitmap);
		}

		if (startHardwareCursor (cBitmap))
			return;

		m_cMouseSprite = new WSprite (cBitmap.getBounds (), new PixelPoint (0, 0), new PixelPoint (0, 0),
			m_cScreen, cBitmap);
	}

	/** @return false if the pointer has to be drawn as a sprite */
	private boolean startHardwareCursor (WBitmap cBitmap)
	{
		if (!(m_cDisplayDriver instanceof HardwareCursor)
			|| cBitmap.getColorSpace().getValue() != ColorSpace.CS_RGB32)
			return false;
		HardwareCursor cCursor = (HardwareCursor) m_cDisplayDriver;
		int nW = cBitmap.getWidth();
		int nH = cBitmap.getHeight();
		int[] anImage = new int[nW * nH];
		for (int y = 0; y < nH; y++)
		{
			for (int x = 0; x < nW; x++)
			{
				int nPixel = cBitmap.get32 (y * cBitmap.bytesPerLine() + x * 4);
				anImage[y * nW + x] = nPixel == PixelColor.TRANSPARENT_RGB32 ? 0 : nPixel | 0xff000000;
			}
		}
		if (!cCursor.setCursorImage (anImage, nW, nH))
			return false;
		cCursor.moveCursor (m_cMousePos.m_nX, m_cMousePos.m_nY);
		m_cHardwareCursor = cCursor;
		return true;
	}

	/** @return null if the file is missing or cannot be decoded */
	private WBitmap loadMouseImage (String cName)
	{
		try
		{
			JXImage cImage = (new JXImageLoader ()).loadImage (cName);
			if (cImage != null)
				return cImage.getBitmap ();
		}
		catch (Throwable t)
		{
			Debug.out.println ("WDisplay: unable to load mouse pointer image " + cName + ": " + t);
		}
		return null;
	}

	/** Convert a source bitmap to the screen's color space, pixel by pixel. */
	private WBitmap convertToScreenColorSpace(WBitmap source)
	{
		int srcType = source.getColorSpace().getValue();
		int dstType = m_cScreen.getColorSpace().getValue();

		WBitmap target = WBitmap.createWBitmap(
			source.getWidth(), source.getHeight(), m_cScreen.getColorSpace());

		int width = source.getWidth();
		int height = source.getHeight();

		for (int y = 0; y < height; y++)
		{
			for (int x = 0; x < width; x++)
			{
				int srcOff = y * source.bytesPerLine() + x * pixelSize(srcType);
				int dstOff = y * target.bytesPerLine() + x * pixelSize(dstType);

				if (srcType == ColorSpace.CS_RGB16 && dstType == ColorSpace.CS_RGB16)
				{
					target.set16(dstOff, source.get16(srcOff));
				}
				else if (srcType == ColorSpace.CS_RGB16 && dstType == ColorSpace.CS_CMAP8)
				{
					short rgb16 = source.get16(srcOff);
					if ((rgb16 & 0xffff) == PixelColor.TRANSPARENT_RGB15)
					{
						// transparency sentinel: pure white -> TRANSPARENT_CMAP8
						target.set8(dstOff, (byte) PixelColor.TRANSPARENT_CMAP8);
					}
					else
					{
						PixelColor c = PixelColor.fromRGB16(rgb16);
						int gray = (((c.m_nRed & 0xff) * 30) + ((c.m_nGreen & 0xff) * 59) +
								((c.m_nBlue & 0xff) * 11)) / 100;
						target.set8(dstOff, (byte) gray);
					}
				}
				else if (srcType == ColorSpace.CS_RGB16 && dstType == ColorSpace.CS_RGB32)
				{
					short rgb16 = source.get16(srcOff);
					target.set32(dstOff, (rgb16 & 0xffff) == PixelColor.TRANSPARENT_RGB15
						? PixelColor.TRANSPARENT_RGB32 : PixelColor.RGB16toRGB32(rgb16));
				}
				else if (srcType == ColorSpace.CS_CMAP8 && dstType == ColorSpace.CS_RGB16)
				{
					byte cmap8 = source.get8(srcOff);
					if (cmap8 == (byte) PixelColor.TRANSPARENT_CMAP8)
					{
						target.set16(dstOff, (short) PixelColor.TRANSPARENT_RGB15);
					}
					else
					{
						target.set16(dstOff, m_cScreen.getColorSpace().CMAP8toRGB16(cmap8));
					}
				}
				else if (srcType == ColorSpace.CS_CMAP8 && dstType == ColorSpace.CS_CMAP8)
				{
					target.set8(dstOff, source.get8(srcOff));
				}
				else if (srcType == ColorSpace.CS_RGB32 && dstType == ColorSpace.CS_RGB32)
				{
					target.set32(dstOff, source.get32(srcOff));
				}
				// Other combinations fall through: target pixel stays at its default (0).
			}
		}

		return target;
	}

	/** Bytes per pixel for a given color space. */
	private int pixelSize(int colorSpace)
	{
		switch (colorSpace)
		{
			case ColorSpace.CS_CMAP8:  return 1;
			case ColorSpace.CS_CMAP4:  return 1;
			case ColorSpace.CS_GRAY8:  return 1;
			case ColorSpace.CS_GRAY4:  return 1;
			case ColorSpace.CS_RGB15:  return 2;
			case ColorSpace.CS_RGB16:  return 2;
			case ColorSpace.CS_RGBA15: return 2;
			case ColorSpace.CS_RGB24:  return 3;
			case ColorSpace.CS_RGB32:  return 4;
			case ColorSpace.CS_RGBA32: return 4;
			default:                   return 1;
		}
	}
	public WBitmap getScreenBitmap ()
	{
		return m_cScreen;
	}
	public PixelRect getScreenResolution ()
	{
		return new PixelRect (m_cScreen.getBounds());
	}
	public int setMode (int nWidth, int nHeight, ColorSpace eColorSpace)
	{
		int nError;	
		
		; // Debug.out.println ("WDisplay::SetMode() " + nWidth + "/" + nHeight + "/" + eColorSpace);
		/*
		FramebufferConfigurationTemplate cConf[] = (FramebufferConfigurationTemplate[])m_cDisplayDriver.getSupportedConfigurations();
		if (cConf == null)
			throw new Error ("WDisplay::WDisplay() unable to get a suitable video mode!");
		FramebufferConfiguration mode = new FramebufferConfiguration (cConf[0].xresolution, cConf[0].yresolution,
			cConf[0].colorSpace);			
		*/
		FramebufferConfiguration mode = new FramebufferConfiguration (nWidth, nHeight, eColorSpace);			
		m_cDisplayDriver.open ((DeviceConfiguration)mode);			
		m_cScreen = WBitmap.createWBitmap (m_cDisplayDriver, 
			nWidth, nHeight, eColorSpace, 
			m_cDisplayDriver.getBytesPerLine(),
			m_cDisplayDriver.getFrameBuffer (),
			m_cDisplayDriver.getFrameBufferOffset ());
		this.nWidth = nWidth;
		this.nHeight = nHeight;
		return 0;					
	}
    public int getWidth() {
	return nWidth;
    }
    public int getHeight() {
	return nHeight;
    }
	public void startUpdate ()
	{
		WSprite.hide();
		m_cDisplayDriver.startUpdate ();
	}
	public void endUpdate ()
	{
		m_cDisplayDriver.endUpdate ();
		WSprite.unhide();
	}
	public PixelPoint getMousePos ()
	{
		return new PixelPoint (m_cMousePos);
	}
	private void movePointer ()
	{
		if (m_cHardwareCursor != null)
		{
			m_cHardwareCursor.moveCursor (m_cMousePos.m_nX, m_cMousePos.m_nY);
			return;
		}
		startUpdate ();
		m_cMouseSprite.moveTo (m_cMousePos);
		endUpdate ();
	}
	void moveMouseBy (int nDeltaX, int nDeltaY)
	{
		m_cMousePos.m_nX += nDeltaX;
		m_cMousePos.m_nY += nDeltaY;
		if (m_cMousePos.m_nX < 0)
			m_cMousePos.m_nX = 0;
		if (m_cMousePos.m_nY < 0)
			m_cMousePos.m_nY = 0;
		if (m_cMousePos.m_nX >= m_cScreen.width())
			m_cMousePos.m_nX = m_cScreen.width() - 1;
		if (m_cMousePos.m_nY >= m_cScreen.height())
			m_cMousePos.m_nY = m_cScreen.height() - 1;
		movePointer ();
	}
    void moveMouseTo (int nPosX, int nPosY)
    {
		m_cMousePos.m_nX = nPosX;
		m_cMousePos.m_nY = nPosY;
		if (m_cMousePos.m_nX < 0)
			m_cMousePos.m_nX = 0;
		if (m_cMousePos.m_nY < 0)
			m_cMousePos.m_nY = 0;
		if (m_cMousePos.m_nX >= m_cScreen.width())
			m_cMousePos.m_nX = m_cScreen.width() - 1;
		if (m_cMousePos.m_nY >= m_cScreen.height())
			m_cMousePos.m_nY = m_cScreen.height() - 1;
		movePointer ();
    }

	static byte s_anMouseShape[] = {
		(byte)0xfe, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0xfe, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0x03, (byte)0xfe, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0x03, (byte)0x03, (byte)0xfe, (byte)0xff, (byte)0xff, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0xfe, (byte)0xff, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0xfe, (byte)0xff, (byte)0xff,
		(byte)0xfe, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0x03, (byte)0xfe, (byte)0xff,
		(byte)0xfe, (byte)0xfe, (byte)0xfe, (byte)0xfe, (byte)0xfe, (byte)0xfe, (byte)0xfe, (byte)0xfe
	};
};
