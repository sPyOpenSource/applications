package jx.awt.image;

import java.util.*;
import jx.zero.*;
import jx.zero.memory.*;


/**
 * This class implements a picture parser for the PPM 24-bit raw
 * format.
 */
public class PPMParser
    implements JXImageParser {
    
    private MemoryInputStream mem;
    private int width;
    private int height;

    
    /** Reads a complete line from the input stream. */
    private String readLine(MemoryInputStream memStream) {
	StringBuilder s = new StringBuilder();
	char c;
	do {
	    c = (char) memStream.read();
	    if (c != '\n')
		s.append(c);
	} while (c != '\n');
	//System.out.println("read " + s);
	return s.toString();
    }

    /**
     * Opens the JX boot file system and gets a stream to the
     * specified file, if existing.
     */
    private MemoryInputStream getFileStream(String name) {
	BootFS bootFS = (BootFS) InitialNaming.getInitialNaming().lookup("BootFS");
        if (bootFS == null)
	    throw new Error("No BootFS found!");
	return new MemoryInputStream(bootFS.getFile(name));
    }

    /** Reads the next non-comment, non-empty header token/line content. */
    private String readHeaderLine(MemoryInputStream memStream) {
	String line = readLine(memStream);
	while (line != null) {
	    String trimmed = line.trim();
	    if (trimmed.length() == 0 || trimmed.startsWith("#")) {
		line = readLine(memStream);
		continue;
	    }
	    return trimmed;
	}
	throw new Error("Unexpected end of PPM header");
    }

    /**
     * Implemented from JXImageParser. It just checks the file version and,
     * if fitting, reads the picture's dimensions and sets the seek pointer
     * to the start position of the file's picture data.
     */
    @Override
    public void readImageFile(String name) {
	// get stream for file
	mem = getFileStream(name);
	// check PPM version
	String magic = readHeaderLine(mem);
	if (!magic.startsWith("P6"))
	    throw new Error("Unsupported file format: " + magic);

	// width/height may be on one line or split across tokens/lines
	StringTokenizer st = new StringTokenizer(readHeaderLine(mem), " \t\r");
	width = Integer.parseInt(st.nextToken());
	if (st.hasMoreTokens()) {
	    height = Integer.parseInt(st.nextToken());
	} else {
	    height = Integer.parseInt(new StringTokenizer(readHeaderLine(mem), " \t\r").nextToken());
	}

	// max color value (usually 255). It may follow on the same line as dimensions.
	if (st.hasMoreTokens()) {
	    /* maxval consumed */ st.nextToken();
	} else {
	    readHeaderLine(mem);
	}
    }

    /**
     * Implemented from JXImageParser. Gets the width of the picture.
     */
    @Override
    public int getImageWidth() {
	return width;
    }

    /**
     * Implemented from JXImageParser. Gets the height of the picture.
     */
    @Override
    public int getImageHeight() {
	return height;
    }

    /**
     * Implemented from JXImageParser. Gets the red color part of a pixel.
     * Note that this implementation would not work if the loading
     * algorithm in JXImageLoader would be altered too much!
     */
    @Override
    public int getRedAt(int x, int y) {
	return mem.read();
    }
    /**
     * Implemented from JXImageParser. Gets the green color part of a pixel.
     * Note that this implementation would not work if the loading
     * algorithm in JXImageLoader would be altered too much!
     */
    @Override
    public int getGreenAt(int x, int y) {
	return mem.read();
    }
    /**
     * Implemented from JXImageParser. Gets the blue color part of a pixel.
     * Note that this implementation would not work if the loading
     * algorithm in JXImageLoader would be altered too much!
     */
    @Override
    public int getBlueAt(int x, int y) {
	return mem.read();
    }
}
