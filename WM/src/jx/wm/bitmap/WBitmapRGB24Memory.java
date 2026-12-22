package jx.wm.bitmap;

import jx.zero.*;
import jx.devices.fb.*;

/**
 * A screen with 3 bytes per pixel (blue, green, red), as many simulators and
 * BIOSes offer it.
 *
 * To all other classes this is an RGB32 bitmap: offsets and bytesPerLine() count
 * 4 bytes per pixel, and only the methods here, which access the memory, know the
 * real layout.
 */
public class WBitmapRGB24Memory extends WBitmapRGB32Memory
{
	/** real length of a line in bytes; m_nBytesPerLine is the RGB32 one */
	private final int m_nPitch;
	/** a real offset is simply 3/4 of the RGB32 offset */
	private final boolean m_bLinear;

	public WBitmapRGB24Memory (FramebufferDevice cDisplayDriver, int nWidth, int nHeight, int nBytesPerLine, Memory cMemory, int nOffset)
	{
		super (cDisplayDriver, nWidth, nHeight, nBytesPerLine, cMemory, nOffset);
		m_nPitch = nBytesPerLine;
		m_bLinear = nBytesPerLine % 3 == 0;
		m_nBytesPerLine = m_bLinear ? nBytesPerLine / 3 * 4 : nWidth * 4;
	}

	/** Real position in m_cMemory of an RGB32 offset. */
	private int position (int nOffset)
	{
		if (m_bLinear)
			return m_nOffset + (nOffset >> 2) * 3;
		int y = nOffset / m_nBytesPerLine;
		return m_nOffset + y * m_nPitch + ((nOffset - y * m_nBytesPerLine) >> 2) * 3;
	}

        @Override
	public void set32 (int nOffset, int nValue)
	{
		int p = position (nOffset);
		m_cMemory.set8 (p, (byte)nValue);
		m_cMemory.set8 (p + 1, (byte)(nValue >> 8));
		m_cMemory.set8 (p + 2, (byte)(nValue >> 16));
	}

        @Override
	public int get32 (int nOffset)
	{
		int p = position (nOffset);
		return (m_cMemory.get8 (p) & 0xff) | ((m_cMemory.get8 (p + 1) & 0xff) << 8)
			| ((m_cMemory.get8 (p + 2) & 0xff) << 16);
	}

        @Override
	public void fill32 (int nOffset, int nLen, int nValue)
	{
		// single pixels up to a word boundary, then 4 pixels in 3 words
		while (nLen > 0 && (position (nOffset) & 3) != 0)
		{
			set32 (nOffset, nValue);
			nOffset += 4;
			nLen--;
		}
		int c = nValue & 0xffffff;
		int w0 = c | (c << 24);
		int w1 = (c >>> 8) | (c << 16);
		int w2 = (c >>> 16) | (c << 8);
		int p = position (nOffset) >> 2;
		while (nLen >= 4)
		{
			m_cMemory.set32 (p, w0);
			m_cMemory.set32 (p + 1, w1);
			m_cMemory.set32 (p + 2, w2);
			p += 3;
			nOffset += 16;
			nLen -= 4;
		}
		while (nLen > 0)
		{
			set32 (nOffset, nValue);
			nOffset += 4;
			nLen--;
		}
	}

        @Override
	void moveLine32 (int nDst, int nSrc, int nLen)
	{
		m_cMemory.move (position (nDst), position (nSrc), nLen * 3);
	}

        @Override
	void copyLine32 (WBitmapMemory cSource, int nSrc, int nDst, int nLen)
	{
		copyPixels32 (cSource, nSrc, nDst, nLen);
	}

        @Override
	boolean isPacked ()
	{
		return true;
	}
}
