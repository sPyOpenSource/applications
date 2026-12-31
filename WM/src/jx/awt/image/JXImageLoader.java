package jx.awt.image;

import jx.awt.*;
import jx.devices.fb.*;


/**
 * Loads a picture from disk. It is designed to support several parser
 * classes for different file formats.
 * To make a new file format accessible for the JXImageLoader, you have
 * to extend both methods to recognize the new type, and to write a new
 * parser class which must implement JXImageParser.
 */
public class JXImageLoader {

    /** Constant for an unknown file type */
    private final int UNKNOWN = 0;
    /** Constant for a PPM 24-bit raw file*/
    private final int PPMFILE = 1;
    /** Constant for a PNG file*/
    private final int PNGFILE = 2;


    
    /**
     * Tries to recognize the file type by evaluating the file extension.
     */
    private int getFileType(String name) {
	String s = name.trim().toLowerCase();
	
	if (s.endsWith(".ppm"))
	    return PPMFILE;
	if (s.endsWith(".png"))
	    return PNGFILE;
	return UNKNOWN;
    }
    
    /**
     * Loads the specified file into an image. First the type is checked,
     * then the associated parser class is called to prepare the file for
     * import. In the last step, the file content is transformed into an
     * image.
     * @param name
     * @return 
     */
    public JXImage loadImage(String name) {
	JXImage image;
	JXImageParser p;
	PNGParser png = null;
	// find out file type and invoke parser
	int type = getFileType(name);
	switch (type) {
	case PPMFILE:p = new PPMParser();break;
	case PNGFILE:png = new PNGParser();p = png;break;
	case UNKNOWN:
	default:
	    System.out.println("Type of " + name + " is unknown!");
	    return null;
	}
	// prepare file for evaluation
	p.readImageFile(name);
	int width = p.getImageWidth();
	int height = p.getImageHeight();
	System.out.println("got image size " + width + "x" + height);
	// prepare new image
	image = JXImage.createImage(width, height);
	// load file data into image
	// the loading algorithm should stay exactly as it is, otherwise
	// it would be very difficult to write a parser that doesn't
	// load the whole file in memory before evaluation.
	PixelRect pRect = new PixelRect(0, 0, 0, 0);
	PixelColor color = new PixelColor(0, 0, 0, 0);
	for (int y = 0; y < height; y++)
	    for (int x = 0; x < width; x++) {
		pRect.setTo(x, y, x, y);
		int r = p.getRedAt(x, y);
		int g = p.getGreenAt(x, y);
		int b = p.getBlueAt(x, y);
		if (png != null) {
		    // white means transparent in a bitmap: opaque white becomes
		    // the color next to it
		    if (png.isTransparentAt(x, y))
			r = g = b = 255;
		    else if (r >= 248 && g >= 252 && b >= 248)
			g = 248;
		}
		color.setTo(r, g, b, 0);
		image.getBitmap().drawLine(pRect, pRect, color, DrawingMode.OVER);
	    }
	return image;
    }
}
