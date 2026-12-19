package jCPU.x86;

import static jCPU.MCS51.MCS51JVGAConsole.F8x16;
import j51.swing.JVGAConsole;
import j51.swing.VgaPeripheral;
import java.awt.*;
import java.awt.image.*;
import javax.swing.*;

public class X86VgaPeripheral extends VgaPeripheral {
    public static final int VGA_MEM_BASE = 0xB8000;
    private static final int VGA_PORT_BASE = 0x3C0;
    private static final int WIDTH = 80, HEIGHT = 25, CHAR_W = 8, CHAR_H = 16;
    private static final int GFX_W = 320, GFX_H = 200;

    private final char[][] txt = new char[HEIGHT][WIDTH];
    private final int[][] colFG = new int[HEIGHT][WIDTH];
    private final int[][] colBG = new int[HEIGHT][WIDTH];
    private final Color[] colTable = new Color[16];

    private final int[] pixels = new int[GFX_W * GFX_H];
    private final int[] palette = new int[256];

    /** The text screen, 640x400; its pixels are written directly. Only the AWT thread uses it. */
    private BufferedImage backImage;
    private int[] backPixels;
    /** Cells written since they were last drawn: set by the guest, cleared by paint(). */
    private final boolean[] dirty = new boolean[WIDTH * HEIGHT];
    /** Repaints the text screen when the guest has changed it; started by the first paint. */
    private Timer textTimer;
    private static final int TEXT_REFRESH_MS = 16;
    /** Incremented by the guest's write thread; read by the AWT thread when painting. */
    private volatile int textVersion;
    /** Last textVersion rendered into backImage; accessed only on the AWT thread. */
    private int paintedVersion = -1;
    private BufferedImage gfxImg;
    private final int[] rowBuf = new int[GFX_W];

    private final int mode = 0;
    private final int miscReg = 0;
    private int seqRegIdx = 0;
    private int crtRegIdx = 0;
    private int gfxRegIdx = 0;
    private int attRegIdx = 0;

    private final JVGAConsole display;

    /* A linear framebuffer in emulated RAM, 32-bit pixels with blue in the
     * lowest byte (UEFI GraphicsOutput's BGRX), which as a little-endian int
     * is exactly TYPE_INT_RGB.  Set and read only on the AWT thread; the
     * guest draws into RAM directly, so a timer repaints it. */
    private byte[] fbMemory;
    private int fbBase, fbWidth, fbHeight, fbStride;
    private BufferedImage fbImage;
    private Timer fbTimer;
    private Timer fbWatch;
    private static final int FB_REFRESH_MS = 40;
    private static final int FB_WATCH_MS = 200;

    public X86VgaPeripheral() {
        colTable[0] = new Color(0x000000);
        colTable[1] = new Color(0x00007F);
        colTable[2] = new Color(0x007F00);
        colTable[3] = new Color(0x007F7F);
        colTable[4] = new Color(0x7F0000);
        colTable[5] = new Color(0x7F007F);
        colTable[6] = new Color(0x7F7F00);
        colTable[7] = new Color(0x7F7F7F);
        colTable[8] = new Color(0x4F4F4F);
        colTable[9] = new Color(0x0000FF);
        colTable[10] = new Color(0x00FF00);
        colTable[11] = new Color(0x00FFFF);
        colTable[12] = new Color(0xFF0000);
        colTable[13] = new Color(0xFF00FF);
        colTable[14] = new Color(0xFFFF00);
        colTable[15] = new Color(0xFFFFFF);
        for (int i = 0; i < 16; i++)
            palette[i] = colTable[i].getRGB();
        int idx = 16;
        for (int r = 0; r < 6; r++)
            for (int g = 0; g < 6; g++)
                for (int b = 0; b < 6; b++)
                    palette[idx++] = (r * 51) << 16 | (g * 51) << 8 | (b * 51);
        for (int i = 0; i < 24; i++)
            palette[idx++] = (i * 11) << 16 | (i * 11) << 8 | (i * 11);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                txt[y][x] = ' ';
                colFG[y][x] = 7;
            }
        }
        display = new JVGAConsole(this);
    }

    @Override
    public JComponent getDisplay() {
        return display;
    }

    /**
     * Show a framebuffer of {@code width} x {@code height} 32-bit pixels at
     * {@code base} in {@code memory}, instead of the text screen, until
     * {@link #showText()}.
     */
    public void showFramebuffer(byte[] memory, int base, int width, int height, int pixelsPerScanLine) {
        SwingUtilities.invokeLater(() -> {
            fbMemory = memory;
            fbBase = base;
            fbWidth = width;
            fbHeight = height;
            fbStride = pixelsPerScanLine;
            stopWatch();
            fbImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            resizeWindow(new Dimension(width, height));
            if (fbTimer == null) {
                fbTimer = new Timer(FB_REFRESH_MS, e -> display.repaint());
            }
            fbTimer.start();
            display.repaint();
        });
    }

    /**
     * Keep showing the text screen until something is drawn into the
     * framebuffer, then show the framebuffer.  Applications usually draw
     * into the mode that is already set without calling SetMode, as on a
     * real machine whose screen shows whatever is in video memory.
     */
    public void watchFramebuffer(byte[] memory, int base, int width, int height, int pixelsPerScanLine) {
        SwingUtilities.invokeLater(() -> {
            stopWatch();
            fbWatch = new Timer(FB_WATCH_MS, e -> {
                int end = base + pixelsPerScanLine * 4 * height;
                for (int i = base; i < end; i++) {
                    if (memory[i] != 0) {
                        stopWatch();
                        showFramebuffer(memory, base, width, height, pixelsPerScanLine);
                        return;
                    }
                }
            });
            fbWatch.start();
        });
    }

    private void stopWatch() {
        if (fbWatch != null) {
            fbWatch.stop();
            fbWatch = null;
        }
    }

    /** Go back to the 80x25 text screen. */
    public void showText() {
        SwingUtilities.invokeLater(() -> {
            stopWatch();
            if (fbImage == null) {
                return;
            }
            fbMemory = null;
            fbImage = null;
            if (fbTimer != null) {
                fbTimer.stop();
            }
            resizeWindow(null);
            backImage = null;               // redraw every cell
            display.repaint();
        });
    }

    private void resizeWindow(Dimension size) {
        display.setPreferredSize(size);
        Window w = SwingUtilities.getWindowAncestor(display);
        if (w != null) {
            w.pack();
            w.setVisible(true);
            w.toFront();
        }
    }

    /** Show the window the screen is in, in front of the others. */
    public void bringToFront() {
        SwingUtilities.invokeLater(() -> {
            Window w = SwingUtilities.getWindowAncestor(display);
            if (w != null) {
                w.setVisible(true);
                w.toFront();
            }
        });
    }

    private void paintFramebuffer(Graphics g) {
        int[] dst = ((DataBufferInt) fbImage.getRaster().getDataBuffer()).getData();
        if (fbStride == fbWidth) {                  // rows are contiguous: one copy
            java.nio.ByteBuffer.wrap(fbMemory, fbBase, fbWidth * fbHeight * 4)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(dst);
            g.drawImage(fbImage, 0, 0, display);
            return;
        }
        for (int y = 0; y < fbHeight; y++) {
            java.nio.ByteBuffer.wrap(fbMemory, fbBase + y * fbStride * 4, fbWidth * 4)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                    .get(dst, y * fbWidth, fbWidth);
        }
        g.drawImage(fbImage, 0, 0, display);
    }

    public void writeMemory(int addr, int value) {
        if (addr < VGA_MEM_BASE || addr >= VGA_MEM_BASE + WIDTH * HEIGHT * 2) return;
        int offset = addr - VGA_MEM_BASE;
        int x = (offset / 2) % WIDTH;
        int y = (offset / 2) / WIDTH;
        if ((offset & 1) == 0) {
            txt[y][x] = (char) (value & 0xFF);
        } else {
            colFG[y][x] = value & 0x0F;
            colBG[y][x] = (value >> 4) & 0x0F;
        }
        dirty[y * WIDTH + x] = true;
        // Signal a new text-buffer version instead of clearing backImage
        // directly: paint() runs on the AWT thread and must remain the sole
        // owner of the image cache (clearing it here races with getGraphics()).
        // textTimer repaints: a repaint() per byte costs the guest more than the write.
        textVersion++;
    }

    /**
     * Dump the current VGA text buffer to the console, showing only lines
     * that contain non-space characters.  Useful when no GUI window is
     * available (e.g. headless environments).
     */
    public void dumpText() {
        // With a screen this would print the whole screen for every character.
        if (!GraphicsEnvironment.isHeadless()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int y = 0; y < HEIGHT; y++) {
            StringBuilder line = new StringBuilder();
            boolean nonEmpty = false;
            for (int x = 0; x < WIDTH; x++) {
                char ch = txt[y][x];
                if (ch == 0) ch = ' ';
                line.append(ch);
                if (ch != ' ') nonEmpty = true;
            }
            if (nonEmpty) {
                sb.append(line).append('\n');
            }
        }
        String out = sb.toString();
        if (!out.isEmpty()) {
            System.out.print(out);
            System.out.flush();
        }
    }

    public int readMemory(int addr) {
        if (addr < VGA_MEM_BASE || addr >= VGA_MEM_BASE + WIDTH * HEIGHT * 2) return 0;
        int offset = addr - VGA_MEM_BASE;
        int x = (offset / 2) % WIDTH;
        int y = (offset / 2) / WIDTH;
        if ((offset & 1) == 0) {
            return txt[y][x] & 0xFF;
        } else {
            return (colFG[y][x] & 0x0F) | ((colBG[y][x] & 0x0F) << 4);
        }
    }

    @Override
    public byte read(int port) {
        int offset = port - VGA_PORT_BASE;
        switch (offset) {
            case 0x0A: return (byte) 0; // Input Status 1 (dummy)
            case 0x05: return (byte) 0x20; // Feature Control
            default: return 0;
        }
    }

    @Override
    public void write(int port, byte value) {
        int offset = port - VGA_PORT_BASE;
        switch (offset) {
            case 0x02: attRegIdx = value & 0x1F; break;
            case 0x04: seqRegIdx = value & 0x07; break;
            case 0x0E: crtRegIdx = value & 0x1F; break;
            case 0x0A: gfxRegIdx = value & 0x0F; break;
        }
    }

    @Override
    public void paint(Graphics g) {
        if (fbImage != null) {
            paintFramebuffer(g);
        } else if (mode == 0) {
            if (textTimer == null) {
                textTimer = new Timer(TEXT_REFRESH_MS, e -> {
                    if (paintedVersion != textVersion && fbImage == null) {
                        display.repaint();
                    }
                });
                textTimer.start();
            }
            int version = textVersion;
            if (backImage == null) {
                backImage = new BufferedImage(WIDTH * CHAR_W, HEIGHT * CHAR_H, BufferedImage.TYPE_INT_RGB);
                backPixels = ((DataBufferInt) backImage.getRaster().getDataBuffer()).getData();
                java.util.Arrays.fill(dirty, true);
                paintedVersion = version - 1;
            }
            if (paintedVersion != version) {
                // Read the version first: a cell written after this is dirty again next time.
                paintedVersion = version;
                for (int c = 0; c < dirty.length; c++) {
                    if (dirty[c]) {
                        dirty[c] = false;
                        drawChar(c % WIDTH, c / WIDTH);
                    }
                }
            }
            g.drawImage(backImage, 0, 0, display);
        } else {
            if (gfxImg == null)
                gfxImg = new BufferedImage(GFX_W, GFX_H, BufferedImage.TYPE_INT_RGB);
            paintGfx(g);
        }
    }

    private void paintGfx(Graphics g) {
        for (int y = 0; y < GFX_H; y++) {
            int off = y * GFX_W;
            for (int x = 0; x < GFX_W; x++)
                rowBuf[x] = palette[pixels[off + x] & 0xFF];
            gfxImg.setRGB(0, y, GFX_W, 1, rowBuf, 0, 0);
        }
        g.drawImage(gfxImg, 0, 0, display);
    }

    /** Draw one cell straight into the text screen's pixels. */
    private void drawChar(int x, int y) {
        int fg = colTable[colFG[y][x]].getRGB();
        int bg = colTable[colBG[y][x]].getRGB();
        int glyph = ((int) txt[y][x] & 0xFF) * CHAR_H;
        int stride = WIDTH * CHAR_W;
        int p = y * CHAR_H * stride + x * CHAR_W;
        for (int j = 0; j < CHAR_H; j++, p += stride) {
            int bits = F8x16[glyph + j];
            for (int i = 0; i < CHAR_W; i++) {
                backPixels[p + i] = (bits & (0x80 >> i)) != 0 ? fg : bg;
            }
        }
    }
}
