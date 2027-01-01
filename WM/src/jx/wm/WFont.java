package jx.wm;

import jx.zero.*;
import jx.devices.fb.*;

public class WFont
{
	int 	m_nAscender;
	int	m_nDescender;
	int	m_nLineGap;
	static Glyph	s_acGlyphs[] = new Glyph[256];
	/** Maps a Unicode code point (>= 256) to an index in s_acGlyphsExt, or -1. */
	static int		s_aiGlyphIndex[] = new int[65536];
	/** Extended glyphs for non-Latin-1 characters (CJK, etc.). */
	static Glyph	s_acGlyphsExt[] = new Glyph[19];
	public static final int	NUM_FONT_GRAYS = 2;
	
	static
	{
		for (int i = 0; i < s_aiGlyphIndex.length; i++)
			s_aiGlyphIndex[i] = -1;
		// CJK Unified Ideographs appended to default.fon (see gen_cjk_font.py)
		s_aiGlyphIndex[0x4E00] = 0;  // CJK UNIFIED IDEOGRAPH-4E00 (one)
		s_aiGlyphIndex[0x4E8C] = 1;  // CJK UNIFIED IDEOGRAPH-4E8C (two)
		s_aiGlyphIndex[0x4E09] = 2;  // CJK UNIFIED IDEOGRAPH-4E09 (three)
		s_aiGlyphIndex[0x5341] = 3;  // CJK UNIFIED IDEOGRAPH-5341 (ten)
		s_aiGlyphIndex[0x53E3] = 4;  // CJK UNIFIED IDEOGRAPH-53E3 (mouth)
		s_aiGlyphIndex[0x65E5] = 5;  // CJK UNIFIED IDEOGRAPH-65E5 (sun/day)
		s_aiGlyphIndex[0x4EBA] = 6;  // CJK UNIFIED IDEOGRAPH-4EBA (person)
		s_aiGlyphIndex[0x5927] = 7;  // CJK UNIFIED IDEOGRAPH-5927 (big)
		s_aiGlyphIndex[0x4E2D] = 8;  // CJK UNIFIED IDEOGRAPH-4E2D (middle)
		s_aiGlyphIndex[0x4E0A] = 9;  // CJK UNIFIED IDEOGRAPH-4E0A (up)
		s_aiGlyphIndex[0x4E0B] = 10; // CJK UNIFIED IDEOGRAPH-4E0B (down)
		s_aiGlyphIndex[0x5C0F] = 11; // CJK UNIFIED IDEOGRAPH-5C0F (small)
		s_aiGlyphIndex[0x5C71] = 12; // CJK UNIFIED IDEOGRAPH-5C71 (mountain)
		s_aiGlyphIndex[0x7530] = 13; // CJK UNIFIED IDEOGRAPH-7530 (field)
		s_aiGlyphIndex[0x6C34] = 14; // CJK UNIFIED IDEOGRAPH-6C34 (water)
		s_aiGlyphIndex[0x706B] = 15; // CJK UNIFIED IDEOGRAPH-706B (fire)
		s_aiGlyphIndex[0x6728] = 16; // CJK UNIFIED IDEOGRAPH-6728 (tree)
		s_aiGlyphIndex[0x5FC3] = 17; // CJK UNIFIED IDEOGRAPH-5FC3 (heart)
		s_aiGlyphIndex[0x91D1] = 18; // CJK UNIFIED IDEOGRAPH-91D1 (gold/metal)
	}
	public class FontHeight
	{
  		public int	nAscender;  // Pixels from baseline to top of glyph (positive)
  		public int	nDescender; // Pixels from baseline to bottom of glyph (negative)
  		public int	nLineGap;   // Space between lines (positive)
		
		public FontHeight ()
		{
		}
		public int ascender()
		{
			return nAscender;
		}
		public int descender()
		{
			return nDescender;
		}
		public int lineGap()
		{
			return nLineGap;
		}
	};
	public WFont ()
	{
		m_nAscender  = 9;
		m_nDescender = 4;
		m_nLineGap   = 1;
	}
	public int ascender ()
	{
		return m_nAscender;
	}
	public int descender ()
	{
		return m_nDescender;
	}
	public int lineGap ()
	{
		return m_nLineGap;
	}
	public void getFontHeight (WFontHeight cFontHeight)
	{
		cFontHeight.nAscender 	= m_nAscender;
		cFontHeight.nDescender 	= m_nDescender;
		cFontHeight.nLineGap 	= m_nLineGap;
	}
	public Glyph getGlyph (int nIndex)
	{
		nIndex &= 0x7fffffff;
		if (nIndex < s_acGlyphs.length)
			return s_acGlyphs[nIndex];
		int extIdx = s_aiGlyphIndex[nIndex];
		if (extIdx >= 0)
			return s_acGlyphsExt[extIdx];
		return null;
	}

	/** True if an extended (non-Latin-1) glyph mapping exists for this code point. */
	public static boolean hasExtendedGlyph(int codePoint)
	{
		codePoint &= 0x7fffffff;
		if (codePoint < 256)
			return false;
		return s_aiGlyphIndex[codePoint] >= 0;
	}
	static public void scanFonts ()
	{	
		Naming naming = InitialNaming.getInitialNaming();
		; // Debug.out.println ("WFont::scanFonts()");
		BootFS cBootFS = (BootFS)naming.lookup ("BootFS");
		if (cBootFS == null)
		{
			Debug.out.println ("WFont::scanFont() unable to find BootFS");
			return;
		}
		ReadOnlyMemory cDefaultFont = cBootFS.getFile ("default.fon");
		if (cDefaultFont == null)
		{
			Debug.out.println ("WFont::scanFonts() unable to open 'default.fon'");
			return;
		}
		for (int i = 0; i < 256; i++)
		{
			s_acGlyphs[i] = new Glyph();
			s_acGlyphs[i].m_cBounds = new PixelRect (0, 0, 9, 14);
			s_acGlyphs[i].m_nAdvance = 9;
			s_acGlyphs[i].m_nBytesPerLine = 9;
			s_acGlyphs[i].m_anRaster = new byte[9 * 14];
			//Debug.out.println ("lineOffset for " + i + ": " + ((i / 16) * (14 * 9 * 16) + ((i % 16) * 9)));
			for (int y = 0; y < 14; y++)
			{
				int lineOffset = (i / 16) * (14 * 9 * 16) + ((i % 16) * 9) + (y * 9 * 16);				
				for (int x = 0; x < 9; x ++)
				{
					s_acGlyphs[i].m_anRaster[y*9 + x] =
						cDefaultFont.get8 (lineOffset + x);
				}
			}
		}

		// Load extended (non-Latin-1) glyphs appended to default.fon.
		// They follow the 256 base glyphs (256 * 126 = 32256 bytes), stored
		// sequentially without stride: 14 lines x 9 bytes per glyph.
		int extOffset = 256 * 126;
		for (int idx = 0; idx < s_acGlyphsExt.length; idx++)
		{
			s_acGlyphsExt[idx] = new Glyph();
			s_acGlyphsExt[idx].m_cBounds = new PixelRect (0, 0, 9, 14);
			s_acGlyphsExt[idx].m_nAdvance = 9;
			s_acGlyphsExt[idx].m_nBytesPerLine = 9;
			s_acGlyphsExt[idx].m_anRaster = new byte[9 * 14];
			for (int y = 0; y < 14; y++)
			{
				for (int x = 0; x < 9; x ++)
				{
					s_acGlyphsExt[idx].m_anRaster[y*9 + x] =
						cDefaultFont.get8 (extOffset + y * 9 + x);
				}
			}
			extOffset += 126;
		}
	}
        @Override
	public String toString ()
	{
		return "WFont(default.fon)";
	}
};
