package jx.awt.peer;

import java.awt.Color;
import java.util.*;
import jx.zero.*;
import jx.zero.memory.MemoryInputStream; 
import jx.bootrc.*;

/**
 * This class contains all colors used in the current
 * JX AWT scheme. It also provides a mechanism to load
 * color definitions from a file.
 */
public class JXColors {

    // standard style: flat, in the colors of FlatLaf's light theme.
    // To replace it by another scheme, call loadColorInformation() or
    // assign other colors here.
    public static Color normalTextColor = Color.black;
    public static Color menuTextColor = Color.black;
    public static Color textTextColor = Color.black;
    public static Color disabledTextColor = new Color(140, 140, 140);
    public static Color normalBgColor = new Color(242, 242, 242);
    public static Color menuBgColor = Color.white;
    public static Color menuSelTextColor = Color.white;
    public static Color menuSelBgColor = new Color(38, 117, 191);
    public static Color textBgColor = Color.white;
    public static Color disabledBgColor = new Color(242, 242, 242);
    public static Color arrowColor = new Color(102, 102, 102);
    public static Color disabledArrowColor = new Color(171, 171, 171);
    public static Color caretColor = Color.black;
    public static Color hoverColor = new Color(230, 230, 230);
    public static Color focusColor = new Color(137, 176, 212);
    public static Color checkboxBgColor = Color.white;
    public static Color checkboxFgColor = Color.white;

    // colors of the flat controls
    public static Color borderColor = new Color(194, 194, 194);
    public static Color separatorColor = new Color(209, 209, 209);
    public static Color accentColor = new Color(38, 117, 191);
    public static Color buttonBgColor = Color.white;
    public static Color buttonHoverColor = new Color(247, 247, 247);
    public static Color buttonPressedColor = new Color(230, 230, 230);
    public static Color scrollTrackColor = new Color(245, 245, 245);
    public static Color thumbColor = new Color(219, 219, 219);
    public static Color thumbHoverColor = new Color(194, 194, 194);
    public static Color thumbPressedColor = new Color(168, 168, 168);

    /**
     * The JX color file name
     */
    private String colorFile = "jxcolors.ini";
    
    /**
     * Used by loadColorInformation() to access config file and parse
     * color values.
     */
    private Color parseColor(ConfigFile conf, String key, Color fallback) {
	String s = conf.get(key);
	if (s == null)
	    return fallback;
	StringTokenizer st = new StringTokenizer(s, ",");
	int r = Integer.parseInt(st.nextToken().trim());
	int g = Integer.parseInt(st.nextToken().trim());
	int b = Integer.parseInt(st.nextToken().trim());
	return new Color(r, g, b);
    }

    /**
     * Loads color information from the JX color file and replaces the
     * colors of the current scheme that the file names.
     */
    public void loadColorInformation() {
        BootFS bootFS = (BootFS) InitialNaming.getInitialNaming().lookup("BootFS");
        if (bootFS == null)
	    throw new Error("No BootFS found!");
        ReadOnlyMemory mem = bootFS.getFile(colorFile);
        if (mem == null)
	    throw new Error("File " + colorFile + " not found!");
	ConfigFile conf = new ConfigFile(mem);
	// a key that is not in the file keeps its color
	normalTextColor = parseColor(conf, "normalTextColor", normalTextColor);
	menuTextColor = parseColor(conf, "menuTextColor", menuTextColor);
	textTextColor = parseColor(conf, "textTextColor", textTextColor);
	disabledTextColor = parseColor(conf, "disabledTextColor", disabledTextColor);
	normalBgColor = parseColor(conf, "normalBgColor", normalBgColor);
	menuBgColor = parseColor(conf, "menuBgColor", menuBgColor);
	menuSelTextColor = parseColor(conf, "menuSelTextColor", menuSelTextColor);
	menuSelBgColor = parseColor(conf, "menuSelBgColor", menuSelBgColor);
	textBgColor = parseColor(conf, "textBgColor", textBgColor);
	disabledBgColor = parseColor(conf, "disabledBgColor", disabledBgColor);
	arrowColor = parseColor(conf, "arrowColor", arrowColor);
	disabledArrowColor = parseColor(conf, "disabledArrowColor", disabledArrowColor);
	caretColor = parseColor(conf, "caretColor", caretColor);
	hoverColor = parseColor(conf, "hoverColor", hoverColor);
	focusColor = parseColor(conf, "focusColor", focusColor);
	checkboxBgColor = parseColor(conf, "checkboxBgColor", checkboxBgColor);
	checkboxFgColor = parseColor(conf, "checkboxFgColor", checkboxFgColor);
	borderColor = parseColor(conf, "borderColor", borderColor);
	separatorColor = parseColor(conf, "separatorColor", separatorColor);
	accentColor = parseColor(conf, "accentColor", accentColor);
	buttonBgColor = parseColor(conf, "buttonBgColor", buttonBgColor);
	buttonHoverColor = parseColor(conf, "buttonHoverColor", buttonHoverColor);
	buttonPressedColor = parseColor(conf, "buttonPressedColor", buttonPressedColor);
	scrollTrackColor = parseColor(conf, "scrollTrackColor", scrollTrackColor);
	thumbColor = parseColor(conf, "thumbColor", thumbColor);
	thumbHoverColor = parseColor(conf, "thumbHoverColor", thumbHoverColor);
	thumbPressedColor = parseColor(conf, "thumbPressedColor", thumbPressedColor);
    }
}
