/**
 * $Id: CPU.java,v 1.1 2007/02/16 07:50:23 mviara Exp $
 * $Name:  $
 *
 *
 * x86
 * 
 * $Log: CPU.java,v $
 * Revision 1.1  2007/02/16 07:50:23  mviara
 * *** empty log message ***
 *
 * Revision 1.2  2005/11/29 03:47:03  mviara
 * Added same bit name.
 *
 * Revision 1.1  2005/11/27 23:59:39  mviara
 * Preliminary version of S400.
 *
 * 
 */
package jCPU.x86;

import jCPU.MCS51.MCS51Peripheral;
import jCPU.MCS51.SfrReadListener;
import jCPU.MCS51.SfrWriteListener;
import jCPU.InterruptStatistic;
import javax.swing.JFrame;

import java.awt.GraphicsEnvironment;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;


class G128x64 extends j51.device.lcd.GLcd implements MCS51Peripheral,
					      SfrWriteListener,
					      SfrReadListener
{
	private final int ADDL = 0xfd;
	private final int ADDH = 0xfe;
	private final int DATA = 0xff;
	
	jCPU.MCS51.CPU cpu;
	private int address = 0;
	
	public G128x64()
	{
		super(128, 64, 2);
	}

        @Override
	public void registerCpu(jCPU.MCS51.CPU cpu)
	{
		this.cpu = cpu;
		cpu.addSfrWriteListener(ADDL, this);
		cpu.addSfrWriteListener(ADDH, this);
		cpu.addSfrWriteListener(DATA, this);

		cpu.addSfrReadListener(DATA, this);
	}

        @Override
	public void sfrWrite(int r,int v)
	{
		switch (r)
		{
			case	ADDL:
				address &= 0xff00;
				address |= v & 0xff;
				break;
			case	ADDH:
				address &= 0x00ff;
				address |= v << 8;
				break;
			case	DATA:
				setMemory(address,(byte)(v & 0xff));
				break;
		}
	}

        @Override
	public int sfrRead(int r)
	{
		return getMemory(address) & 0xff;
	}
}

public class CPU extends jx.disass.x86
{
	private final X86Core core;
	private final X86UefiFirmware uefi;
	private final X86UhciController uhci;
	private X86EthernetNic nic;
	private X86PciConfigPeripheral pciConfig;
        private JFrame vgaFrame;
	private X86VgaPeripheral vga;
	private X86UartPeripheral uart;
	private X86IdeController ide;
	private X86FloppyDrive floppy;
	private X86BiosFirmware bios;
	private X86KeyboardController keyboard;
	private X86MouseController mouse;
	private boolean traceExecution;

	public CPU() throws Exception
	{
		core = new X86Core(X86Core.DEFAULT_MEMORY_SIZE);
		core.setActiveExecutor(new i8086());

		// VGA text/graphics memory at 0xB8000, VGA I/O ports 0x3C0-0x3DA
		vga = new X86VgaPeripheral();
		for (int port = 0x3C0; port <= 0x3DA; port++) {
			core.registerPort(port, vga);
		}
		// Forward VGA text memory writes (0xB8000-0xBFFFF) to the VGA peripheral
		// so the display updates when boot-sector code writes to video memory.
		core.setVgaMemWrite(addr -> vga.writeMemory(addr, core.readMem8(addr)));
		// UART COM1 at I/O ports 0x3F8-0x3FF
		uart = new X86UartPeripheral();
		for (int port = 0x3F8; port <= 0x3FF; port++) {
			core.registerPort(port, uart);
		}
		// 8254 timer (0x40-0x43) and port B (0x61), which gates and reads PIT channel 2
		X86PitPeripheral pit = new X86PitPeripheral(core);
		for (int port = 0x40; port <= 0x43; port++) {
			core.registerPort(port, pit);
		}
		core.registerPort(0x61, pit);
		// IDE primary channel: data/error/features/sector count/sector/cylinder/drive-head/status-command
		// (0x1F0-0x1F7) and alternate status/device control (0x3F6)
		ide = new X86IdeController();
		try {
			ide.setMaster(new X86IdeHardDrive("QEMU HARDDISK", 65536, null));
			ide.setSlave(new X86IdeCdrom("QEMU CDROM", 0, null));
		} catch (IOException ignore) { }
		for (int port = 0x1F0; port <= 0x1F7; port++) {
			core.registerPort(port, ide);
		}
		core.registerPort(0x3F6, ide);

		// UHCI USB host controller at I/O ports 0xE000-0xE011 (2 ports)
		uhci = new X86UhciController(0xE000, 2);
		for (int port = 0xE000; port <= 0xE011; port++) {
			core.registerPort(port, uhci);
		}

		// Marvell Yukon 88E8055 NIC at I/O ports 0x300-0x31F
		nic = new X86EthernetNic(null);
		for (int port = 0x300; port <= 0x31F; port++) {
			core.registerPort(port, nic);
		}

		// PCI configuration space ports (CONFIG_ADDRESS 0xCF8, CONFIG_DATA 0xCFC)
		pciConfig = new X86PciConfigPeripheral();
		for (int port = 0xCF8; port <= 0xCFF; port++) {
			core.registerPort(port, pciConfig);
		}

		// UEFI firmware
		uefi = new X86UefiFirmware(core, ide, uart, vga);

		// Floppy disk drive (drive 0x00, blank until an image is attached).
		// The BIOS reads the boot sector from here when booting from floppy.
		floppy = new X86FloppyDrive("FLOPPY", 2880, null);
		bios = new X86BiosFirmware(core, floppy, vga, uart);
		// INT 0x10 / 0x13 BIOS services (used by boot-sector code).
		core.setIntHandler((c, vector) -> bios.handleInt(vector));

		// PS/2 keyboard controller (ports 0x60/0x64) and auxiliary mouse channel.
		mouse = new X86MouseController();
		keyboard = new X86KeyboardController(bios, mouse);
		mouse.setKeyboardController(keyboard);
		core.registerPort(0x60, keyboard);
		core.registerPort(0x64, keyboard);

		// The two 8259 PICs; the CPU takes their interrupts when IF is set.
		X86PicPeripheral pic = new X86PicPeripheral(core);
		for (int port : new int[] { 0x20, 0x21, 0xA0, 0xA1 }) {
			core.registerPort(port, pic);
		}
		core.setInterruptController(pic);
		pit.connectIrq(pic);                    // IRQ 0
		keyboard.connectIrq(pic);               // IRQ 1 and IRQ 12
		uart.connectIrq(pic, 4);                // COM1

		enableVga(vga);
		setOscillator(11184000);
	}

	public X86Core getCore() {
		return core;
	}

	/** The display adapter, whose screen is the "VGA - x86" window. */
	public X86VgaPeripheral getVga() {
		return vga;
	}

    @Override
    public int code(int address)
    {
        return core.readMem8(address) & 0xFF;
    }

    @Override
    public int getCodeSize()
    {
        return core.getMemSize();
    }

	/**
	 * Run the UEFI boot sequence: locate the ESP via GPT, load
	 * \EFI\BOOT\BOOTIA32.EFI via FAT+PE, and return its entry point.
	 * Caller should set PC to the returned address before stepping.
         * @return 
	 */
	public long uefiBoot()
	{
		long entryPoint = uefi.boot();
		if (entryPoint != 0 && uefi.isPe32Plus()) {
			setLongMode(true);
		}
		return entryPoint;
	}

	public boolean uefiInitialized()
	{
		return uefi.isInitialized();
	}

	/**
	 * Load an OVMF.fd UEFI firmware image into simulated memory.
	 *
	 * <p>The image is loaded so that it ends at the top of the 4GB address
	 * space (0xFFFFFFFF), matching how QEMU places OVMF for IA32.  The IA32
	 * reset vector at 0xFFFFFFF0 therefore maps into the loaded image, and
	 * {@link #setPC(int)} should be called with 0xFFFFFFF0 before starting.</p>
	 *
         * @param path
	 * @return the number of bytes loaded, or -1 if the file could not be read.
	 */
	public int loadOvmf(String path)
	{
		try
		{
			byte[] data = Files.readAllBytes(Paths.get(path));
			// Load so the image ends at the top of available physical memory,
			// matching QEMU's OVMF placement relative to the RAM top.
			int base = core.getMemSize() - data.length;
			for (int i = 0; i < data.length; i++)
			{
				core.writeMem8(base + i, data[i]);
			}
			System.out.println("OVMF.fd loaded: " + data.length + " bytes at 0x" +
					Integer.toHexString(base) +
					", reset vector at 0x" + Integer.toHexString(base + data.length - 16) +
					" -> FD offset 0x" + Integer.toHexString(data.length - 16));
			return data.length;
		}
		catch (IOException e)
		{
			return -1;
		}
	}

	/**
	 * Return the reset vector address for an OVMF image loaded by {@link
	 * #loadOvmf}: 16 bytes below the top of physical memory.
         * @return 
	 */
	public int getOvmfResetVector()
	{
		return core.getMemSize() - 16;
	}

	/**
	 * Replace the IDE master drive with a raw sector disk image (e.g. a floppy
	 * or hard disk {@code .img} file).  The image size must be a multiple of
	 * 512 bytes.  After attaching, use {@link #uefiBoot()} to attempt a UEFI
	 * boot (GPT-partitioned images only), or read files from a FAT-formatted
	 * image using the FAT filesystem reader.
	 *
	 * @param path path to the raw sector disk image file
	 * @throws IOException if the image cannot be read or its size is not sector-aligned
	 */
	public void attachDiskImage(String path) throws IOException
	{
		java.io.File file = new java.io.File(path);
		long size = file.length();
		if (size % X86IdeDevice.SECTOR_SIZE != 0) {
			throw new IOException("Disk image size (" + size + " bytes) is not a multiple of "
					+ X86IdeDevice.SECTOR_SIZE + " bytes: " + path);
		}
		int sectorCount = (int) (size / X86IdeDevice.SECTOR_SIZE);
		X86IdeHardDrive drive = new X86IdeHardDrive("Disk Image: " + file.getName(), sectorCount, path);
		ide.setMaster(drive);
		System.out.println("Disk image attached: " + path + " (" + sectorCount + " sectors, "
				+ size + " bytes)");
	}

	/**
	 * Attach a raw floppy disk image to the floppy drive.  The image size must
	 * be a multiple of 512 bytes (e.g. 2880 sectors = 1.44 MB).  After
	 * attaching, use {@link #floppyBoot()} to attempt a BIOS floppy boot.
	 *
	 * @param path path to the raw floppy disk image file
	 * @throws IOException if the image cannot be read or its size is not sector-aligned
	 */
	public void attachFloppyImage(String path) throws IOException
	{
		java.io.File file = new java.io.File(path);
		long size = file.length();
		if (size % X86IdeDevice.SECTOR_SIZE != 0) {
			throw new IOException("Floppy image size (" + size + " bytes) is not a multiple of "
					+ X86IdeDevice.SECTOR_SIZE + " bytes: " + path);
		}
		int sectorCount = (int) (size / X86IdeDevice.SECTOR_SIZE);
		floppy = new X86FloppyDrive("Floppy Image: " + file.getName(), sectorCount, path);
		bios = new X86BiosFirmware(core, floppy, vga, uart);
		core.setIntHandler((c, vector) -> bios.handleInt(vector));
		System.out.println("Floppy image attached: " + path + " (" + sectorCount + " sectors, "
				+ size + " bytes)");
	}

	/**
	 * BIOS boot from floppy disk (INT 0x19).  Reads the boot sector from the
	 * floppy drive, verifies the {@code 0x55AA} signature, loads it to
	 * physical {@code 0x7C00}, sets {@code DL = 0x00}, and jumps to
	 * {@code 0x0000:0x7C00}.
	 *
	 * @return true if a bootable floppy sector was found and control
	 *         transferred to {@code 0x7C00}.
	 */
	public boolean floppyBoot()
	{
		boolean ok = bios.floppyBoot();
		if (ok) {
			// A legacy boot runs through real mode, protected mode and into
			// long mode; the x86-64 executor runs 16-, 32- and 64-bit code
			// and implements the CPUID and MSR instructions the boot sector
			// uses, which the i8086 executor does not.
			core.setActiveExecutor(new X86Amd64());
		}
		return ok;
	}

	/**
	 * Returns the floppy drive so callers can inspect or reattach media.
         * @return 
	 */
	public X86FloppyDrive getFloppyDrive()
	{
		return floppy;
	}

	/**
	 * Returns the BIOS firmware so callers can queue keyboard input
	 * (see {@link X86BiosFirmware#pushKey(int)}).
         * @return 
	 */
	public X86BiosFirmware getBios()
	{
		return bios;
	}

	/**
	 * Returns the IDE controller so callers can inspect or reattach drives.
         * @return 
	 */
	public X86IdeController getIdeController()
	{
		return ide;
	}

	public void setPC(int pc)
	{
		core.setPC(pc);
	}

	@Override
	public int pc()
	{
		return core.getPC();
	}

	@Override
	public void pc(int address)
	{
		core.setPC(address);
	}

	@Override
	public boolean supportsStepOver()
	{
		return true;
	}

	@Override
	public void pass() throws Exception
	{
		core.stepOver();
	}

	@Override
	public void reset()
	{
		core.reset();
	}

	@Override
	public int getInterruptCount()
	{
		return core.getInterruptCount();
	}

	@Override
	public InterruptStatistic getInterruptAt(int i)
	{
		return core.getInterruptAt(i);
	}

	/**
	 * Enable 64-bit long mode and switch the instruction executor to the
	 * x86-64 decoder.  Call this before starting execution of a PE32+
	 * (x64) UEFI application.
         * @param longMode
	 */
	public void setLongMode(boolean longMode)
	{
		core.setLongMode(longMode);
		if (longMode) {
			core.setActiveExecutor(new X86Amd64());
		} else {
			core.setActiveExecutor(new i8086());
		}
	}

	public boolean isLongMode()
	{
		return core.isLongMode();
	}

	public long getPC64()
	{
		return core.getPC64();
	}

	public void setPC64(long pc)
	{
		core.setPC64(pc);
	}

	public void setTraceExecution(boolean trace)
	{
		this.traceExecution = trace;
	}

	public boolean isTraceExecution()
	{
		return traceExecution;
	}

        @Override
	public void stopSimulation()
	{
		core.stopSimulation();
	}

	public void dumpRegisters()
	{
		System.out.println("=== X86 Registers ===");
		if (core.isLongMode()) {
			System.out.println(String.format("  RAX=0x%016X  RBX=0x%016X  RCX=0x%016X  RDX=0x%016X",
					core.getReg64(X86Core.REG_RAX), core.getReg64(X86Core.REG_RBX),
					core.getReg64(X86Core.REG_RCX), core.getReg64(X86Core.REG_RDX)));
			System.out.println(String.format("  RSI=0x%016X  RDI=0x%016X  RBP=0x%016X  RSP=0x%016X",
					core.getReg64(X86Core.REG_RSI), core.getReg64(X86Core.REG_RDI),
					core.getReg64(X86Core.REG_RBP), core.getReg64(X86Core.REG_RSP)));
			System.out.println(String.format("  R8=0x%016X  R9=0x%016X  R10=0x%016X  R11=0x%016X",
					core.getReg64(X86Core.REG_R8), core.getReg64(X86Core.REG_R9),
					core.getReg64(X86Core.REG_R10), core.getReg64(X86Core.REG_R11)));
			System.out.println(String.format("  R12=0x%016X R13=0x%016X R14=0x%016X R15=0x%016X",
					core.getReg64(X86Core.REG_R12), core.getReg64(X86Core.REG_R13),
					core.getReg64(X86Core.REG_R14), core.getReg64(X86Core.REG_R15)));
			System.out.println(String.format("  RIP=0x%016X RFLAGS=0x%016X",
					core.getPC64(), core.getRflags64()));
		} else {
			System.out.println(String.format("  EAX=0x%08X  EBX=0x%08X  ECX=0x%08X  EDX=0x%08X",
					core.getReg(0), core.getReg(3), core.getReg(1), core.getReg(2)));
			System.out.println(String.format("  ESI=0x%08X  EDI=0x%08X  EBP=0x%08X  ESP=0x%08X",
					core.getReg(6), core.getReg(7), core.getReg(5), core.getReg(4)));
			System.out.println(String.format("  PC=0x%08X  FLAGS=0x%08X",
					core.getPC(), core.getFlags()));
		}
	}

	/**
	 * Show the VGA console window by default (skipped in headless environments).
	 */
	private void enableVga(X86VgaPeripheral vga) {
		if (GraphicsEnvironment.isHeadless()) {
			return;
		}
		vgaFrame = new JFrame("VGA - x86");
		vgaFrame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		vgaFrame.getContentPane().add(vga.getDisplay());
		vgaFrame.pack();
		vgaFrame.setLocationRelativeTo(null);
		vgaFrame.setVisible(true);

		// Forward host keyboard input to the emulated keyboard controller so
		// guest software can read keys via INT 0x16 or the PS/2 data port.
		// Keys go to the focused component, so the screen takes the focus
		// whenever its window is active, and gets Tab too.
		javax.swing.JComponent screen = vga.getDisplay();
		screen.setFocusable(true);
		screen.setFocusTraversalKeysEnabled(false);
		vgaFrame.addWindowFocusListener(new java.awt.event.WindowAdapter() {
			@Override
			public void windowGainedFocus(java.awt.event.WindowEvent e) {
				screen.requestFocusInWindow();
			}
		});
		screen.addKeyListener(new KeyListener() {
			/* IBM PC/AT scancode set 1, with the 0xE0 prefix folded into bit 8.
			 * The guest keyboard driver decodes these to its own key codes, so
			 * the host key must map to the matching physical key, not to the
			 * character it produced (the host may use a different layout). */
			private int scanOf(KeyEvent e) {
				int keyCode = e.getKeyCode();
				int loc = e.getKeyLocation();
				boolean right = loc == KeyEvent.KEY_LOCATION_RIGHT;
				boolean numpad = loc == KeyEvent.KEY_LOCATION_NUMPAD;
				if (right) {
					switch (keyCode) {
						case KeyEvent.VK_CONTROL: return 0x11D;
						case KeyEvent.VK_SHIFT: return 0x136;
						case KeyEvent.VK_ALT: return 0x138;
						default: break;
					}
				}
				if (numpad) {
					switch (keyCode) {
						case KeyEvent.VK_ENTER: return 0x11C;
						case KeyEvent.VK_DIVIDE: return 0x135;
						case KeyEvent.VK_MULTIPLY: return 0x36;
						case KeyEvent.VK_SUBTRACT: return 0x4A;
						case KeyEvent.VK_ADD: return 0x4E;
						case KeyEvent.VK_DECIMAL: return 0x53;
						case KeyEvent.VK_0: return 0x52;
						case KeyEvent.VK_1: return 0x4F;
						case KeyEvent.VK_2: return 0x50;
						case KeyEvent.VK_3: return 0x51;
						case KeyEvent.VK_4: return 0x4B;
						case KeyEvent.VK_5: return 0x4C;
						case KeyEvent.VK_6: return 0x4D;
						case KeyEvent.VK_7: return 0x47;
						case KeyEvent.VK_8: return 0x48;
						case KeyEvent.VK_9: return 0x49;
						default: break;
					}
				}
				switch (keyCode) {
					case KeyEvent.VK_ESCAPE: return 0x01;
					case KeyEvent.VK_1: return 0x02;
					case KeyEvent.VK_2: return 0x03;
					case KeyEvent.VK_3: return 0x04;
					case KeyEvent.VK_4: return 0x05;
					case KeyEvent.VK_5: return 0x06;
					case KeyEvent.VK_6: return 0x07;
					case KeyEvent.VK_7: return 0x08;
					case KeyEvent.VK_8: return 0x09;
					case KeyEvent.VK_9: return 0x0A;
					case KeyEvent.VK_0: return 0x0B;
					case KeyEvent.VK_MINUS: return 0x0C;
					case KeyEvent.VK_EQUALS: return 0x0D;
					case KeyEvent.VK_BACK_SPACE: return 0x0E;
					case KeyEvent.VK_TAB: return 0x0F;
					case KeyEvent.VK_Q: return 0x10;
					case KeyEvent.VK_W: return 0x11;
					case KeyEvent.VK_E: return 0x12;
					case KeyEvent.VK_R: return 0x13;
					case KeyEvent.VK_T: return 0x14;
					case KeyEvent.VK_Y: return 0x15;
					case KeyEvent.VK_U: return 0x16;
					case KeyEvent.VK_I: return 0x17;
					case KeyEvent.VK_O: return 0x18;
					case KeyEvent.VK_P: return 0x19;
					case KeyEvent.VK_OPEN_BRACKET: return 0x1A;
					case KeyEvent.VK_CLOSE_BRACKET: return 0x1B;
					case KeyEvent.VK_ENTER: return 0x1C;
					case KeyEvent.VK_CONTROL: return 0x1D;      // left Ctrl
					case KeyEvent.VK_A: return 0x1E;
					case KeyEvent.VK_S: return 0x1F;
					case KeyEvent.VK_D: return 0x20;
					case KeyEvent.VK_F: return 0x21;
					case KeyEvent.VK_G: return 0x22;
					case KeyEvent.VK_H: return 0x23;
					case KeyEvent.VK_J: return 0x24;
					case KeyEvent.VK_K: return 0x25;
					case KeyEvent.VK_L: return 0x26;
					case KeyEvent.VK_SEMICOLON: return 0x27;
					case KeyEvent.VK_QUOTE: return 0x28;
					case KeyEvent.VK_BACK_QUOTE: return 0x29;
					case KeyEvent.VK_SHIFT: return 0x2A;      // left Shift
					case KeyEvent.VK_BACK_SLASH: return 0x2B;
					case KeyEvent.VK_Z: return 0x2C;
					case KeyEvent.VK_X: return 0x2D;
					case KeyEvent.VK_C: return 0x2E;
					case KeyEvent.VK_V: return 0x2F;
					case KeyEvent.VK_B: return 0x30;
					case KeyEvent.VK_N: return 0x31;
					case KeyEvent.VK_M: return 0x32;
					case KeyEvent.VK_COMMA: return 0x33;
					case KeyEvent.VK_PERIOD: return 0x34;
					case KeyEvent.VK_SLASH: return 0x35;
					case KeyEvent.VK_ALT: return 0x38;       // left Alt
					case KeyEvent.VK_SPACE: return 0x39;
					case KeyEvent.VK_CAPS_LOCK: return 0x3A;
					case KeyEvent.VK_F1: return 0x3B;
					case KeyEvent.VK_F2: return 0x3C;
					case KeyEvent.VK_F3: return 0x3D;
					case KeyEvent.VK_F4: return 0x3E;
					case KeyEvent.VK_F5: return 0x3F;
					case KeyEvent.VK_F6: return 0x40;
					case KeyEvent.VK_F7: return 0x41;
					case KeyEvent.VK_F8: return 0x42;
					case KeyEvent.VK_F9: return 0x43;
					case KeyEvent.VK_F10: return 0x44;
					case KeyEvent.VK_NUM_LOCK: return 0x45;
					case KeyEvent.VK_SCROLL_LOCK: return 0x46;
					case KeyEvent.VK_PRINTSCREEN: return 0x54;
					case KeyEvent.VK_F11: return 0x57;
					case KeyEvent.VK_F12: return 0x58;
					case KeyEvent.VK_PAUSE: return 0x59;
					/* E0-prefixed keys: bit 8 marks the prefix for the guest. */
					case KeyEvent.VK_INSERT: return 0x152;
					case KeyEvent.VK_DELETE: return 0x153;
					case KeyEvent.VK_HOME: return 0x147;
					case KeyEvent.VK_END: return 0x14F;
					case KeyEvent.VK_PAGE_UP: return 0x149;
					case KeyEvent.VK_PAGE_DOWN: return 0x151;
					case KeyEvent.VK_LEFT: return 0x14B;
					case KeyEvent.VK_UP: return 0x148;
					case KeyEvent.VK_RIGHT: return 0x14D;
					case KeyEvent.VK_DOWN: return 0x150;
					default: return 0;
				}
			}
			@Override
			public void keyTyped(KeyEvent e) {}
			@Override
			public void keyPressed(KeyEvent e) {
				int scan = scanOf(e);
				if (scan != 0)
					keyboard.pushKey(scan, e.getKeyChar());
			}
			@Override
			public void keyReleased(KeyEvent e) {
				int scan = scanOf(e);
				if (scan != 0)
					keyboard.pushKey(scan | 0x80, 0);
			}
		});

		// Forward host mouse input on the screen to the emulated mouse.  The
		// guest negotiates absolute mode during driver setup, so send the host
		// pointer's screen position directly; no homing or delta tracking is
		// needed.  getModifiersEx gives the buttons held after the event, so a
		// release reports the button as up.
		java.awt.event.MouseAdapter mouseInput = new java.awt.event.MouseAdapter() {
			private int buttonsOf(MouseEvent e) {
				int m = e.getModifiersEx();
				int b = 0;
				if ((m & MouseEvent.BUTTON1_DOWN_MASK) != 0) b |= 0x01;
				if ((m & MouseEvent.BUTTON3_DOWN_MASK) != 0) b |= 0x02;
				if ((m & MouseEvent.BUTTON2_DOWN_MASK) != 0) b |= 0x04;
				return b;
			}
			private void move(MouseEvent e) {
				int w = Math.max(1, screen.getWidth());
				int h = Math.max(1, screen.getHeight());
				int x = Math.max(0, Math.min(w - 1, e.getX()));
				int y = Math.max(0, Math.min(h - 1, e.getY()));
				mouse.pushAbsolute(x, y, buttonsOf(e));
			}
			@Override public void mousePressed(MouseEvent e) { screen.requestFocusInWindow(); move(e); }
			@Override public void mouseReleased(MouseEvent e) { move(e); }
			@Override public void mouseMoved(MouseEvent e) { move(e); }
			@Override public void mouseDragged(MouseEvent e) { move(e); }
		};
		vga.getDisplay().addMouseListener(mouseInput);
		vga.getDisplay().addMouseMotionListener(mouseInput);
	}

        @Override
	public int step() throws Exception
	{
		uhci.tick();
		if (core.isLongMode()) {
			long rip = core.getPC64();
			int opcode = core.readMem8((int) rip);
			if (traceExecution)
			{
				System.out.println(String.format("RIP=0x%016X OP=0x%02X RAX=0x%016X RSP=0x%016X",
						rip, opcode, core.getReg64(X86Core.REG_RAX), core.getReg64(X86Core.REG_RSP)));
			}
			return core.step();
		}
		int pc = core.getPC();
		int opcode = core.readMem8(pc);
		if (traceExecution)
		{
			System.out.println(String.format("PC=0x%08X OP=0x%02X EAX=0x%08X ESP=0x%08X",
					pc, opcode, core.getReg(0), core.getReg(4)));
			if (pc < 0xfff00000)
			{
				System.out.println("  *** PC outside OVMF range! Dumping registers:");
				dumpRegisters();
			}
		}
		return core.step();
	}

        @Override
	public void go(int limit) throws Exception
	{
		core.go(limit);
	}
}
