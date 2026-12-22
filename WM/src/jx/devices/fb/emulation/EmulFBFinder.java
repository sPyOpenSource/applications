package jx.devices.fb.emulation;


import jx.devices.DeviceFinder;
import jx.devices.Device;
import jx.zero.*;

import jx.devices.*;
import jx.devices.fb.*;

/**
 * Emulation FB Device finder
 * @author Michael Golm
 */
public class EmulFBFinder implements DeviceFinder {
    @Override
    public Device[] find(Naming naming) {
	FBEmulation fb = (FBEmulation)InitialNaming.getInitialNaming().lookup("FBEmulation");
	if (fb == null) return null;
	// 0x117 is 1024x768x16bpp, the mode boot.rc asks for (279). If GRUB has set
	// a mode already, the kernel keeps that one, whatever its depth is.
	int mode = 0x0117;
	//if (args.length == 1) mode = Integer.parseInt(args[0]);
	if (fb.open(mode) == false) return null;

	return new Device[] { new FBImpl(fb) };
    }
}


class FBImpl implements FramebufferDevice {
    FBEmulation fb;
    ColorSpace m_eColorSpace;
    
    FBImpl(FBEmulation fb){
	this.fb = fb;
	if (fb.getBitsPerPixel() == 32) {
	    m_eColorSpace = new ColorSpace (ColorSpace.CS_RGB32);
	} else if (fb.getBitsPerPixel() == 24) {
	    m_eColorSpace = new ColorSpace (ColorSpace.CS_RGB24);
	} else {
	    if (fb.getBitsPerPixel() != 16)
		Debug.out.println("FBEmulation: " + fb.getBitsPerPixel() + " bits per pixel are not supported, the picture will be wrong");
	    m_eColorSpace = new ColorSpace (ColorSpace.CS_RGB16);
	}
    }
    public int getWidth() {return fb.getWidth();}
    public int getHeight(){return fb.getHeight();}
    public int setMode (int nWidth, int nHeight, ColorSpace eColorSpace){return 0;}
    public void startFrameBufferUpdate () {}
    public void endFrameBufferUpdate (){fb.update();}
    public void startUpdate (){}
    public void endUpdate (){fb.update();}
    public DeviceMemory getFrameBuffer (){return fb.getVideoMemory();}
    public int getFrameBufferOffset (){return 0;}
    public int getBytesPerLine (){return fb.getBytesPerLine();}
    public ColorSpace getColorSpace () {
	return m_eColorSpace;
    }
    public int drawLine (PixelRect cDraw, PixelRect cClipped, PixelColor cColor, DrawingMode nDrawingMode){return -1;}
    public int fillRect (PixelRect cRect[], int nCount, PixelColor cColor, DrawingMode nDrawingMode){return -1;}
    public int bitBlt (PixelRect acOldPos[], PixelRect acNewPos[], int nCount){return -1;}
    public void open(DeviceConfiguration conf){}
    public DeviceConfigurationTemplate[] getSupportedConfigurations (){
		return new DeviceConfigurationTemplate[] {
			new FramebufferConfigurationTemplate(fb.getWidth(), fb.getHeight(), m_eColorSpace)
			    };
    }
    public void close(){}

    @Override
    public int getId() {
        throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
    }
}
