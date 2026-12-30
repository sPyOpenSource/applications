/**
 * $Id: J51.java 70 2010-07-01 09:57:00Z mviara $
 */
package jCPU;

import java.awt.*;
import java.awt.event.*;
import java.awt.datatransfer.StringSelection;
import java.io.*;

import javax.swing.*;
import javax.swing.tree.*;
import assets.Assets;
import j51.swing.J51Panel;
import j51.util.*;
import j51.swing.*;

import jCPU.JVM.ByteCode;
import jCPU.MCS51.CPU;
import jCPU.MCS51.MCS51Performance;
import jCPU.arm.SparseRamRegion;
import jCPU.x86.X86FatFileSystem;
import jCPU.x86.X86IdeController;
import jCPU.x86.X86IdeDevice;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;

import jx.classfile.ClassData;
import jx.classfile.MethodData;
import jx.compiler.persistent.CodeFile;
import jx.compiler.persistent.CompiledClass;
import jx.compiler.persistent.CompiledMethod;
import jx.compiler.persistent.ExtendedDataInputStream;

import nl.lxtreme.arm.memory.Chunk;
import nl.lxtreme.arm.memory.Memory;
import nl.lxtreme.binutils.elf.Elf;
import nl.lxtreme.binutils.elf.ProgramHeader;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 *
 * J51 main Frame.
 *
 * @author Mario Viara
 * @version 1.01
 *
 * 1.01 Added support for menu icon.
 *
 */
public class GUI extends JFrame implements MCS51Performance, ActionListener
{
	private static final Logger log = Logger.getLogger(GUI.class);
	private static GUI instance = null;
	private final J51Panel peripheral;
	private final JRegister register;
        private final JAssembly assembly;
	private final JSfr sfr;
	private final JIdata idata;
	private final JXdata xdata;
	private final JCode code;
	private final JCsr csr;
	private final JTextPane codeText;
	private final JInfo info;
	private final JTextArea messages;
	private final JX86Registers x86Registers;

	private final JLabel statusCpu = new JLabel("CPU: -");
	private final JLabel statusMode = new JLabel("Mode: -");
	private final JLabel statusPc = new JLabel("PC: -");
	private final JLabel statusState = new JLabel("State: -");
	private final JLabel statusEvent = new JLabel(" ");
	private final Timer debugTimer = new Timer(250, e -> refreshDebugState());
	private boolean emulating;

	private JToolBar toolBar = new JToolBar();
	private final JTabbedPane tp;
	private iCPU cpu;
	private JFileChooser fc = null;
	private JButton buttonStop;
	private boolean highlighting = false;
	private AbstractAction actionDebugTrace;
	private AbstractAction actionDebugStep;
	private AbstractAction actionDebugGo;
	private AbstractAction actionDebugStop;
	private AbstractAction actionDebugReset;
	private AbstractAction actionDebugErase;
	private AbstractAction actionToolsProfile;
	private AbstractAction actionToolsStatistics;
	private AbstractAction actionToolsInterrupt;
	private JMenu menuCpu;

	private AbstractAction actionFileLoad;
	private AbstractAction actionFileExit;
	private int minCpuUsage,maxCpuUsage,avgCpuUsage;
	private int cpuTime;
	private Thread thread;
	private JRadioButtonMenuItem first = null;
	private final java.util.ArrayList<J51Panel> panels = new java.util.ArrayList<>();
	private final Assets assets = new Assets();
	private final JSplitPane mainSplit;
	private JSplitPane leftSplit;
	private final JSplitPane bottomSplit;

	/** Optional command-line path to a floppy image to auto-load after CPU selection. */
	private static volatile String autoFloppyPath;

	/** Optional command-line path to an OVMF firmware image to auto-load after CPU selection. */
	private static volatile String autoOvmfPath;

	/** Optional command-line path to a floppy image to auto-attach AND boot after CPU selection. */
	private static volatile String autoFloppyBootPath;

	/** Optional command-line path to a hard disk image to auto-attach AND UEFI-boot after CPU selection. */
	private static volatile String autoHddUefiBootPath;

	private static final int MAX_GUI_CODE_SCAN = 1 << 20;

	GUI(){
		setTitle("J51 1.05 $Revision: 70 $ - Created by mario@viara.eu");

		info = new JInfo();
		register = new JRegister();
		assembly = new JAssembly();
		sfr = new JSfr();
		idata = new JIdata();
		xdata = new JXdata();
		code = new JCode();
		csr = new JCsr();
		codeText = new JTextPane();
		codeText.setFont(new Font("Monospaced", Font.PLAIN, 12));
		installHighlightListener();
		//codeText.setEditable(false);
		peripheral = new JPeripheral();
		messages = new JTextArea(5, 40);
		messages.setEditable(false);
		messages.setFont(new Font("Monospaced", Font.PLAIN, 12));

		x86Registers = new JX86Registers();
		x86Registers.setVisible(false);
		debugTimer.setRepeats(true);
		debugTimer.setInitialDelay(0);

		createMenuBar();
		register.setChangeListener(this);

		tp = new JTabbedPane();
		tp.add("SFR", sfr);
		tp.add("IDATA", idata);
		tp.add("XDATA", xdata);
		tp.add("CODE", new JScrollPane(code));
		tp.add("CSR", csr);

		bottomSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tp, assembly);
		bottomSplit.setResizeWeight(0.5);
		bottomSplit.setOneTouchExpandable(true);
		// The assembler table is empty until code is loaded, so its preferred
		// height is tiny and the vertical split would otherwise collapse it to
		// an unusable sliver (it only becomes readable when maximized / full
		// screen). Clamp both sides to a minimum height and position the
		// divider once the pane has a real size.
		bottomSplit.setDividerLocation(0.58);
		assembly.setMinimumSize(new Dimension(0, 220));
		assembly.setPreferredSize(new Dimension(0, 220));
		tp.setMinimumSize(new Dimension(0, 140));
		// setDividerLocation(double) does nothing before the pane has a size,
		// and while no location is set the split follows the preferred sizes:
		// once the CODE tab fills with memory rows it takes all the height and
		// the assembler is squeezed to nothing.  Whenever the pane is resized
		// and the assembler is below its minimum height, give it half the
		// height (at least its minimum), keeping the CODE tab's minimum.
		bottomSplit.addComponentListener(new java.awt.event.ComponentAdapter() {
			/* Whether a divider location has been set explicitly; until then
			 * the split follows the preferred sizes. */
			private boolean placed;

			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				// After the split pane has laid out its children, so the
				// assembler's height is current.
				SwingUtilities.invokeLater(this::fitAssembly);
			}

			private void fitAssembly() {
				int h = bottomSplit.getHeight() - bottomSplit.getDividerSize();
				if (h <= 0) {
					return;
				}
				int codeMin = tp.getMinimumSize().height;
				// At least half the height, and the assembler's minimum when
				// the CODE tab's minimum still fits beside it.
				int assemblyMin = Math.min(assembly.getMinimumSize().height, h - codeMin);
				int assemblyHeight = Math.max(assemblyMin, h / 2);
				if (placed && assembly.getHeight() >= assemblyMin) {
					return;
				}
				bottomSplit.setDividerLocation(h - assemblyHeight);
				placed = true;
			}
		});

		JPanel leftPanel = new JPanel(new BorderLayout());
		//leftPanel.add(register, BorderLayout.NORTH);
		leftPanel.add(x86Registers, BorderLayout.NORTH);
		leftPanel.add(bottomSplit, BorderLayout.CENTER);

		JScrollPane peripheralScroll = new JScrollPane(peripheral);
		//peripheralScroll.setBorder(BorderFactory.createTitledBorder("Peripheral"));

		mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, peripheralScroll);
		mainSplit.setResizeWeight(0.6);
		mainSplit.setOneTouchExpandable(true);

		JScrollPane messagesScroll = new JScrollPane(messages);
		messagesScroll.setBorder(BorderFactory.createTitledBorder("Messages"));

		JPanel south = new JPanel(new BorderLayout());
		south.add(createStatusBar(), BorderLayout.NORTH);
		south.add(messagesScroll, BorderLayout.CENTER);

		setLayout(new BorderLayout());
		add(toolBar, BorderLayout.NORTH);
		add(mainSplit, BorderLayout.CENTER);
		add(south, BorderLayout.SOUTH);

		panels.add(info);
		panels.add(assembly);
		panels.add(sfr);
		panels.add(idata);
		panels.add(xdata);
		panels.add(code);
		panels.add(csr);
		panels.add(register);
		panels.add(x86Registers);
		panels.add(peripheral);

		addWindowListener(new WindowAdapter()
		{
			@Override
			public void windowClosing(WindowEvent e)
			{
				System.exit(0);
			}
		});

		first.doClick();

		instance = this;
	}

	static public GUI getInstance()
	{
		return instance;
	}

	@Override
	public void actionPerformed(ActionEvent e)
	{
		String source = e.getActionCommand();

		if (source.equals("PC")){
			assembly.update(false);
		}

		if (source.equals("SFR")){
			sfr.update(false);
		}
	}

	public void setCpu(String _name)
	{
		final String name = _name;

		Worker w = new Worker(this, "Setup simulator", "Loading")
		{
			@Override
			public void process()
			{
				try{
					Class c = Class.forName(name);
					setProgress("Loading class");
					iCPU newCpu = (iCPU)c.newInstance();
					final boolean isX86 = newCpu instanceof jCPU.x86.CPU;
					info.reset.setValue(0);
					GUI.this.cpu = newCpu;
					setProgress("Reset cpu");
					reset();

					for (int i = 0 ; i < panels.size() ; i++){
						J51Panel p = panels.get(i);
						setProgress("Initialize  " + p.getTitle());
						p.setCpu(cpu);
					}

					cpu.addPerformanceListener(GUI.this);

					setProgress("Stop simulation");
					emulation(false);
					messages(cpu.toString());
					updateTabs();
					SwingUtilities.invokeLater(() -> {
						if (GUI.this.cpu != newCpu) {
							return;
						}
						code.setWideAddresses(isX86 || newCpu instanceof jCPU.RiscV.CPU);
						x86Registers.setVisible(isX86);
						if (x86Registers.getParent() != null) {
							x86Registers.getParent().revalidate();
						}
						x86Registers.update(true);
						updateStatusBar();
						// Populate the assembler from the current PC right after
						// CPU load so the panel is not empty until the user
						// triggers a PC-related action. For x86 with a boot
						// address, showX86BootAddress() re-bases from the boot
						// PC immediately after.
						assembly.update(false);
						if (isX86) {
							showX86BootAddress((jCPU.x86.CPU) newCpu);
							autoLoad();
							// The VGA window opens while this one is being built,
							// which then covers it.
							((jCPU.x86.CPU) newCpu).getVga().bringToFront();
						}
					});
					setProgress("Garbage collection");
					System.gc();
				} catch (ClassNotFoundException ex) {
					showError("Failed to load " + name + " simulator: class not found. Check j51.conf.", ex);
				} catch (InstantiationException | IllegalAccessException ex) {
					showError("Failed to instantiate " + name + ": " + ex.getMessage() +
							". Ensure class implements iCPU and has public no-arg constructor.", ex);
				} catch (Exception ex) {
					showError("Failed to initialize " + name + ": " + ex.getMessage(), ex);
				}

			}

		};
		w.start();
	}

	private int codeScanSize()
	{
		return cpu == null ? 0 : Math.min(cpu.getCodeSize(), MAX_GUI_CODE_SCAN);
	}

	private void erase()
	{
		for (int i = 0 ; i < codeScanSize() ; i++){
			cpu.code(i, 0xff);
		}
	}

	private void reset()
	{
		cpu.reset();
		// Loaded ESP32-C3 firmware reboots into its app's entry; the reset field is for plain programs.
		if (!(cpu instanceof jCPU.RiscV.CPU rv && rv.hasFirmware())) {
			try{
				cpu.pc(info.reset.getValue());
			} catch (Exception ex) {
			}
		}

		minCpuUsage = 100;
		maxCpuUsage = 0;
		cpuTime = 0;
		avgCpuUsage = 0;
	}

	private void updateTabs()
	{
		if (cpu == null || tp == null){
			return;
		}

		tp.removeAll();

		boolean isRiscV = cpu instanceof jCPU.RiscV.CPU;
		boolean isMcs51 = cpu instanceof jCPU.MCS51.CPU || cpu.getClass().getName().contains("MCS51");
		boolean isJsOrNasm = cpu instanceof jCPU.js.Interpreter || cpu.getClass().getName().contains("nasm");

		// CODE for most architectures; plain text for JS and NASM
		if (isJsOrNasm){
			tp.add("CODE", new JScrollPane(codeText));
		} else {
			tp.add("CODE", new JScrollPane(code));
		}

		// CSR only for RISC-V
		if (isRiscV){
			tp.add("CSR", csr);
		}

		// SFR / IDATA / XDATA only for 8051 family
		if (isMcs51){
			tp.add("SFR", sfr);
			tp.add("IDATA", idata);
			tp.add("XDATA", xdata);
		}

		tp.revalidate();
		tp.repaint();

		if (isJsOrNasm){
			updateCodeText();
		}
	}

	private void updateCodeText()
	{
		if (cpu == null){
			return;
		}
		boolean isJs = cpu instanceof jCPU.js.Interpreter;
		boolean isNasm = cpu.getClass().getName().contains("nasm");
		if (isJs || isNasm){
			refreshHighlight();
			return;
		}
		StringBuilder sb = new StringBuilder();
		int size = cpu.getCodeSize();
		for (int i = 0 ; i < size ; i++){
			if (i % 16 == 0){
				if (i > 0) sb.append('\n');
				sb.append(String.format("%06x  ", i));
			}
			sb.append(String.format("%02x ", cpu.code(i)));
		}
		sb.append('\n');
		codeText.setText(sb.toString());
	}

	private void refreshHighlight()
	{
		if (highlighting || cpu == null){
			return;
		}
		boolean isJs = cpu instanceof jCPU.js.Interpreter;
		boolean isNasm = cpu.getClass().getName().contains("nasm");
		if (!isJs && !isNasm){
			return;
		}
		String lang = isJs ? "js" : "nasm";
		highlighting = true;
		try{
			SyntaxHighlighter.highlight(codeText, lang, codeText.getText());
		} finally {
			highlighting = false;
		}
	}

	private void installHighlightListener()
	{
		codeText.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                        @Override
			public void insertUpdate(javax.swing.event.DocumentEvent e) { requestHighlight(); }
                        @Override
			public void removeUpdate(javax.swing.event.DocumentEvent e) { requestHighlight(); }
                        @Override
			public void changedUpdate(javax.swing.event.DocumentEvent e) { requestHighlight(); }
		});
	}

	private void requestHighlight()
	{
		if (highlighting){
			return;
		}
		boolean isJs = cpu instanceof jCPU.js.Interpreter;
		boolean isNasm = cpu.getClass().getName().contains("nasm");
		if (isJs || isNasm){
			// Defer: the DocumentListener fires while holding the document write lock;
			// setCharacterAttributes would mutate during notification and throw.
			SwingUtilities.invokeLater(new Runnable(){
                                @Override
				public void run(){ refreshHighlight(); }
			});
		}
	}

	public void setCpu(CPU cpu)
	{
		info.reset.setValue(0);

		this.cpu = cpu;
		System.out.println("Reset");
		reset();

		for (int i = 0 ; i < panels.size() ; i++){
			System.out.println("SetCpu" + panels.get(i));
			panels.get(i).setCpu(cpu);
		}

		cpu.addPerformanceListener(this);

		updatePanel(true);
		emulation(false);
		messages(cpu.toString());
		updateTabs();

		autoLoad();
	}

	/**
	 * Attach and boot what the command line named (--floppy, --ovmf,
	 * --floppy-boot, --hdd-uefi-boot) once an x86 CPU is loaded.  Each path
	 * is used once, so choosing a CPU again does not reboot it.
	 */
	private void autoLoad()
	{
		if (GUI.this.cpu instanceof jCPU.x86.CPU x86Cpu) {
			String autoFloppyPath = GUI.autoFloppyPath;
			String autoOvmfPath = GUI.autoOvmfPath;
			String autoFloppyBootPath = GUI.autoFloppyBootPath;
			String autoHddUefiBootPath = GUI.autoHddUefiBootPath;
			GUI.autoFloppyPath = GUI.autoOvmfPath = GUI.autoFloppyBootPath = GUI.autoHddUefiBootPath = null;
			if (autoFloppyPath != null) {
				try {
					x86Cpu.attachFloppyImage(autoFloppyPath);
					messages("Auto-loaded floppy image: " + autoFloppyPath);
				} catch (IOException ex) {
					messages("Failed to auto-load floppy image: " + ex.getMessage());
				}
			}
			if (autoOvmfPath != null) {
				int size = x86Cpu.loadOvmf(autoOvmfPath);
				if (size < 0) {
					messages("Failed to auto-load OVMF firmware: " + autoOvmfPath);
				} else {
					x86Cpu.setPC(x86Cpu.getOvmfResetVector());
					showX86BootAddress(x86Cpu);
					messages("Auto-loaded OVMF firmware: " + size + " bytes. PC set to reset vector 0x"
							+ Integer.toHexString(x86Cpu.getOvmfResetVector())
							+ ". Click Go to start.");
				}
			}
			if (autoFloppyBootPath != null) {
				try {
					x86Cpu.attachFloppyImage(autoFloppyBootPath);
					messages("Auto-attached floppy image: " + autoFloppyBootPath);
					boolean ok = x86Cpu.floppyBoot();
					if (ok) {
						messages("Auto-booted floppy: PC jumped to 0x7C00");
						showX86BootAddress(x86Cpu);
					} else {
						messages("Auto-boot floppy failed: no bootable sector found");
					}
				} catch (IOException ex) {
					messages("Failed to auto-boot floppy: " + ex.getMessage());
				}
			}
			if (autoHddUefiBootPath != null) {
				try {
					x86Cpu.attachDiskImage(autoHddUefiBootPath);
					messages("Auto-attached hard disk: " + autoHddUefiBootPath);
					long entryPoint = x86Cpu.uefiBoot();
					if (entryPoint != 0) {
						messages("UEFI boot entry point: 0x" + Long.toHexString(entryPoint));
						x86Cpu.setPC64(entryPoint);
						showX86BootAddress(x86Cpu);
					} else {
						messages("UEFI boot failed: no bootable ESP found on disk");
					}
				} catch (IOException ex) {
					messages("Failed to auto-boot hard disk UEFI: " + ex.getMessage());
				}
			}
		}
	}

	void addKey(JMenuItem item, int key)
	{
		KeyStroke stroke = KeyStroke.getKeyStroke(key, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
		item.setAccelerator(stroke);
		if (item.getAction() != null) {
			// The toolbar button for the same action shows it in its tooltip.
			item.getAction().putValue(Action.ACCELERATOR_KEY, stroke);
		}
	}

	public void messages(Throwable ex)
	{
		if (!(ex instanceof InterruptedException)){
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
		}

		String msg = ex.getMessage();
		if (msg == null){
			msg = ex.toString();
		}
		messages(msg);
	}

	private void messages(String msg)
	{
		SwingUtilities.invokeLater(() -> {
			messages.append(msg + "\n");
			messages.setCaretPosition(messages.getDocument().getLength());
			if (!msg.startsWith("CPU Usage")) {
				setStatusEvent(msg, msg.startsWith("[ERROR]"));
			}
			updateStatusBar();
		});
	}

	private void showError(String userMessage, Exception ex) {
		messages("[ERROR] " + userMessage);
		if (ex != null) {
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, userMessage, ex);
			ex.printStackTrace(System.out);
		}
	}

	private void emulation(boolean mode)
	{
		emulating = mode;
		if (cpu != null){
			cpu.setEmulation(mode);
		}
		menuCpu.setEnabled(!mode);
		actionDebugErase.setEnabled(!mode);
		actionDebugStop.setEnabled(mode);
		actionDebugReset.setEnabled(!mode);
		actionDebugGo.setEnabled(!mode);
		actionDebugTrace.setEnabled(!mode);
		actionDebugStep.setEnabled(!mode && (cpu == null || cpu.supportsStepOver()));
		actionFileLoad.setEnabled(!mode);
		actionFileExit.setEnabled(!mode);
		actionToolsStatistics.setEnabled(!mode);
		actionToolsProfile.setEnabled(!mode);
		actionToolsInterrupt.setEnabled(!mode);

		for (int i = 0 ; i < panels.size() ; i++)
		{
			panels.get(i).setEmulation(mode);
		}

		if (mode) {
			debugTimer.start();
		} else {
			debugTimer.stop();
		}
		updateStatusBar();
		// Stopped (paused): every view shows the state at the instruction it stopped on.
		updatePanel(!mode);
		if (!mode && cpu instanceof jCPU.x86.CPU) {
			refreshDebugState();
		}
	}

	private void createMenuCpuLine(JMenu m, ButtonGroup g, String name)
	{
		JRadioButtonMenuItem item = new JRadioButtonMenuItem(name, false);

		item.addActionListener((ActionEvent ae) -> {
			setCpu(ae.getActionCommand());
		});

		g.add(item);
		m.add(item);

		if (first == null){
			first = item;
		}
	}

	public Icon getIcon(String name)
	{
		log.log(Level.FINER, "Loading {0}", name);
		Icon icon = assets.getIcon("/assets/images/" + name);

		if (icon == null){
			log.log(Level.INFO, "ImageFactory.getImageIcon - not found: {0}", name);
			return null;
		}

		return icon;
	}

	void addIcon(JMenu menu, String name)
	{
		menu.setIcon(getIcon(name));
	}

	/**
	 * A pause icon in the style of the toolbar's others (a glossy blue disc
	 * with a white symbol), the size of {@code like}.  The icons come from
	 * the assets jar, which has none for pause.
	 */
	private static Icon pauseIcon(Icon like)
	{
		int size = like != null ? like.getIconWidth() : 24;
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(size, size,
				java.awt.image.BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = img.createGraphics();
		g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
		float d = size - 2;
		g.setPaint(new java.awt.GradientPaint(0, 1, new java.awt.Color(0x8DB8FF), 0, size - 1, new java.awt.Color(0x0B2C9E)));
		g.fill(new java.awt.geom.Ellipse2D.Float(1, 1, d, d));
		g.setColor(new java.awt.Color(0x0A1F66));
		g.draw(new java.awt.geom.Ellipse2D.Float(1, 1, d - 1, d - 1));
		g.setColor(java.awt.Color.WHITE);
		float barW = size * 0.16f;
		float barH = size * 0.42f;
		float top = (size - barH) / 2f;
		float gap = size * 0.12f;
		g.fill(new java.awt.geom.Rectangle2D.Float(size / 2f - gap / 2f - barW, top, barW, barH));
		g.fill(new java.awt.geom.Rectangle2D.Float(size / 2f + gap / 2f, top, barW, barH));
		g.dispose();
		return new ImageIcon(img);
	}

	void addIcon(Action action, String name)
	{
		Icon icon = getIcon(name);
		if (icon != null)
			action.putValue(Action.SMALL_ICON, icon);
	}

	private java.util.List<String> readCpuConfig()
	{
		java.util.List<String> cpus = new java.util.ArrayList<>();
                try (BufferedReader rd = new BufferedReader(new FileReader("j51.conf"))) {
                    String line;
                    while ((line = rd.readLine()) != null){
                        if (line.startsWith("#"))
                            continue;
                        if (line.length() < 3)
                            continue;
                        cpus.add(line);
                    }
		} catch (IOException ex) {
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
		}
		if (cpus.isEmpty()){
			cpus.add("j51.intel.P8051");
		}
		return cpus;
	}

	private void writeCpuConfig(java.util.List<String> cpus)
	{
		try {
			PrintWriter pw = new PrintWriter(new FileWriter("j51.conf"));
			for (String cpu : cpus){
				pw.println(cpu);
			}
			pw.close();
		} catch (IOException ex) {
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
		}
	}

	JMenu createMenuCpu()
	{
		menuCpu = new JMenu("CPU", true);
		addIcon(menuCpu, "cpu.gif");
		ButtonGroup buttonGroup = new ButtonGroup();

		java.util.List<String> cpus = readCpuConfig();
		for (String cpu : cpus){
			createMenuCpuLine(menuCpu, buttonGroup, cpu);
		}

		return menuCpu;
	}

	JMenu createMenuLaf()
	{
		JMenu lnf = new JMenu("Look & Feel", true);
		addIcon(lnf, "laf.gif");

		ButtonGroup buttonGroup = new ButtonGroup();
		final UIManager.LookAndFeelInfo[] info = UIManager.getInstalledLookAndFeels();

		for (UIManager.LookAndFeelInfo info1 : info) {
			boolean set = false;
			JRadioButtonMenuItem item = new JRadioButtonMenuItem(info1.getName(), set);
			final String className = info1.getClassName();
			item.addActionListener((ActionEvent ae) -> {
				try{
					UIManager.setLookAndFeel(className);
				} catch (ClassNotFoundException | IllegalAccessException | InstantiationException | UnsupportedLookAndFeelException e) {
					messages(e);
				}
				SwingUtilities.updateComponentTreeUI(GUI.this);
				GUI.this.pack();
			});
			buttonGroup.add(item);
			lnf.add(item);
		}

		lnf.setMnemonic('K');

		return lnf;
	}

	/**
	 * A toolbar button that shows its name under the icon, so the debug
	 * buttons (whose icons look alike) can be told apart, with the menu
	 * shortcut in its tooltip.
	 */
	JButton addToBar(JToolBar bar, Action action)
	{
		JButton b = bar.add(action);
		b.setHideActionText(false);
		b.setVerticalTextPosition(SwingConstants.BOTTOM);
		b.setHorizontalTextPosition(SwingConstants.CENTER);
		b.setFont(b.getFont().deriveFont(Font.PLAIN, 10f));
		String s = (String)action.getValue(Action.NAME);
		if (s != null) {
			Object key = action.getValue(Action.ACCELERATOR_KEY);
			if (key instanceof KeyStroke ks) {
				String mods = InputEvent.getModifiersExText(ks.getModifiers());
				s += "  (" + (mods.isEmpty() ? "" : mods + "+") + KeyEvent.getKeyText(ks.getKeyCode()) + ")";
			}
			b.setToolTipText(s);
		}
		return b;
	}

	private JComponent statusSeparator()
	{
		JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
		separator.setPreferredSize(new Dimension(1, 16));
		return separator;
	}

	private JPanel createStatusBar()
	{
		statusPc.setFont(new Font("Monospaced", Font.PLAIN, 12));
		statusEvent.setFont(new Font("Monospaced", Font.PLAIN, 12));
		statusEvent.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));

		JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
		left.add(statusCpu);
		left.add(statusSeparator());
		left.add(statusMode);
		left.add(statusSeparator());
		left.add(statusPc);
		left.add(statusSeparator());
		left.add(statusState);

		JPanel bar = new JPanel(new BorderLayout());
		bar.add(left, BorderLayout.WEST);
		bar.add(statusEvent, BorderLayout.CENTER);
		Color separator = UIManager.getColor("Separator.foreground");
		bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0,
				separator == null ? Color.GRAY : separator));
		return bar;
	}

	private void updateStatusBar()
	{
		if (cpu == null) {
			statusCpu.setText("CPU: -");
			statusMode.setText("Mode: -");
			statusPc.setText("PC: -");
			statusState.setText("State: -");
			return;
		}

		statusCpu.setText("CPU: " + cpu.getClass().getSimpleName());
		if (cpu instanceof jCPU.x86.CPU x86) {
			String mode = x86.isLongMode() ? "Long"
					: (x86.getCore().isProtectedMode() ? "Protected" : "Real");
			statusMode.setText("Mode: " + mode);
			statusPc.setText(String.format("RIP: 0x%016X", x86.getPC64()));
		} else {
			statusMode.setText("Mode: -");
			statusPc.setText(String.format("PC: 0x%08X", cpu.pc()));
		}
		statusState.setText("State: " + (emulating ? "Running" : "Paused"));
	}

	private void setStatusEvent(String message, boolean error)
	{
		String text = message == null ? "" : message;
		int newline = text.indexOf('\n');
		if (newline >= 0) {
			text = text.substring(0, newline);
		}
		if (text.length() > 160) {
			text = text.substring(0, 157) + "...";
		}
		statusEvent.setText(text);
		Color normal = UIManager.getColor("Label.foreground");
		statusEvent.setForeground(error ? Color.RED
				: (normal == null ? Color.BLACK : normal));
	}

	private void refreshDebugState()
	{
		if (cpu == null) {
			return;
		}
		if (x86Registers.isVisible()) {
			x86Registers.update(false);
		}
		if (cpu instanceof jCPU.x86.CPU && code.isShowing()) {
			code.update(false);
		}
		// Follow the PC in the assembler while the program runs.
		if (cpu instanceof jCPU.x86.CPU && assembly.isShowing()) {
			assembly.update(false);
		}
		updateStatusBar();
	}

	void createMenuBar()
	{
		JMenuBar bar = new JMenuBar();
		bar.add(createMenuFile());
		bar.add(createMenuCpu());
		bar.add(createMenuTools());
		bar.add(createMenuDebug());
		bar.add(createMenuLaf());
		setJMenuBar(bar);
		emulation(false);

		toolBar = new JToolBar();
		addToBar(toolBar, actionDebugGo);
		addToBar(toolBar, actionDebugTrace);
		addToBar(toolBar, actionDebugStep);
		buttonStop = addToBar(toolBar, actionDebugStop);
		addToBar(toolBar, actionDebugReset);
		addToBar(toolBar, actionDebugErase);
		addToBar(toolBar, actionFileLoad);
	}

	@Override
	public void cpuPerformance(int cpu, int elapsed)
	{
		avgCpuUsage = (cpu + avgCpuUsage) / 2;
		cpuTime += elapsed;
		if (cpuTime  > 0){
			if (cpu < minCpuUsage)
				minCpuUsage = cpu;
			if (cpu > maxCpuUsage)
				maxCpuUsage = cpu;

			messages("CPU Usage " + cpu + "%, min " + minCpuUsage + "%, max " + maxCpuUsage + "%, avg " + avgCpuUsage + "%, run " + cpuTime / 1000 + " sec.");
			SwingUtilities.invokeLater(() -> {
				info.updateClock();
			});
		}
	}

	public static JSONObject parseJSONFile(String filename) throws JSONException, IOException {
		String content = new String(Files.readAllBytes(Paths.get(filename)));
		return new JSONObject(content);
	}

	private void loadHex(String name) throws Exception
	{
		try {
			BufferedReader rd;
			java.util.List<String> lines = new java.util.ArrayList<>();

			if(name.endsWith("json")) {
				JSONObject object = parseJSONFile(name);
				Iterator<String> it = object.keys();
				java.util.List array = ((JSONArray)object.get("demo.main")).toList();
				for(Object o : array){
					lines.add(":" + (String)o);
				}
			} else {
				rd = new BufferedReader(new FileReader(name));
				String line;
				while((line = rd.readLine()) != null){
					lines.add(line);
				}
				rd.close();
			}

			int start = 0x10000;
			int end = 0;

			for (String line : lines){
				if (!line.startsWith(":")){
					throw new Exception(name + " is not a valid intel file");
				}

				int lenData = Hex.getByte(line, 1);
				int address = Hex.getWord(line, 3);
				int type    = Hex.getByte(line, 7);

				int chksum = lenData + address / 256 + address + type;

				for (int i = 0 ; i < lenData + 1; i++){
					chksum += Hex.getByte(line, 9 + i * 2);
				}
				chksum &= 0xff;

				if (chksum != 0){
					throw new Exception("Invalid chksum " + Hex.bin2byte(chksum) + " in " + line);
				}

				if (type == 1)
					break;
				if (type == 3)
					continue;

				if (type != 0)
					throw new Exception("Unsupported record type " + type);

				if (address < start)
					start = address;
				if (address + lenData - 1 > end)
					end = address + lenData - 1;
				for (int i = 0 ; i < lenData ; i++){
					cpu.code(address + i, Hex.getByte(line, 9 + i * 2));
				}
			}
			messages(" loaded at " + Hex.bin2word(start) + "-" + Hex.bin2word(end));
		} catch (Exception ex) {
			throw new Exception("Failed to load " + name + " as Intel HEX: " + ex.getMessage(), ex);
		}

		int pos = name.indexOf('.');
		if (pos != -1){
			name = name.substring(0, pos) + ".map";
		}

                try (BufferedReader mapRd = new BufferedReader(new FileReader(name))) {
                    String line;
                    while ((line = mapRd.readLine()) != null){
                        line = line.trim();
                        if (line.startsWith("0C:")){
                            int address = Hex.getWord(line, 3);
                            String label = line.substring(7);
                            label = label.trim();
                            cpu.setCodeName(address, label);
                        }
                    }
		} catch (Exception ex) {
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
		}
	}

	private void loadBin(String path) throws Exception
	{
		try {
			File file = new File(path);
			Elf elf = new Elf(file);
			Memory m = new Memory();
			for (ProgramHeader ph : elf.programHeaders){
				int size = (int) ph.segmentMemorySize;
				if (size <= 0){
					continue;
				}
				Chunk chunk = m.create(ph.virtualAddress, size);
				chunk.data = elf.getSegment(ph);
			}
			for(int i = 0; i < 0x10000; i++){
				cpu.code(i, m.read((int)(i + elf.header.entryPoint)));
			}
		} catch (IOException ex) {
			throw new IOException("Invalid ELF binary " + path + ": " + ex.getMessage(), ex);
		}
	}

	private void loadRawBin(String path) throws Exception
	{
		try {
			File file = new File(path);
			FileInputStream fis = new FileInputStream(file);
			byte[] code = fis.readAllBytes();
			fis.close();
			// An ESP32-C3 flash image is not a program to place at 0: load it as the ROM
			// bootloader would (flash mapped, segments in RAM) and start at the app's entry.
			if (cpu instanceof jCPU.RiscV.CPU rv && jCPU.RiscV.ESP32C3.isFirmwareImage(code)) {
				jCPU.RiscV.ESP32C3.loadFirmware(rv, code);
				messages("ESP32-C3 firmware loaded: " + path + ", entry " + Hex.bin2dword(rv.pc()));
				return;
			}
                        if (cpu instanceof jCPU.arm.CPU){
                            SparseRamRegion ram = method().getMemorySpace();
                            if (ram == null) {
                                throw new IOException("ARM CPU has no memory space; cannot load raw binary");
                            }
                            if (jCPU.arm.Pi2DiskImage.isDiskImage(code)) {
                                int kernelSize = jCPU.arm.Pi2.loadDiskImageInto(
                                        (jCPU.arm.CPU) method(), path);
                                messages("ARM disk image loaded: " + path
                                        + " (kernel7.img, " + kernelSize + " bytes)");
                                return;
                            }
                            ram.load(code);
                        } else {
                            for(int i = 0; i < code.length; i++){
                                cpu.code(i, code[i]);
                            }
                        }
		} catch (IOException ex) {
			throw new IOException("Failed to load raw binary " + path + ": " + ex.getMessage(), ex);
		} catch (RuntimeException | Error ex) {
			throw new IOException("Failed to load raw binary " + path + ": " + ex, ex);
		}
		messages("Raw binary loaded: " + path);
	}

    iCPU method() {
        return cpu;
    }

	private void loadClass(String path) throws Exception
	{
		try {
			File file = new File(path);
			InputStream is = new FileInputStream(file);
			ClassData data = new ClassData(new DataInputStream(is));
			ByteCode.cp = data.getConstantPool();
			for(MethodData method:data.getMethodData()){
				if("main".equals(method.getName())){
					byte[] code = method.getCode().getBytecode();
					for(int i = 0; i < code.length; i++){
						cpu.code(i, code[i]);
					}
				}
			}
		} catch (IOException ex) {
			throw new Exception("Failed to load Java class " + path + ": " + ex.getMessage(), ex);
		}
	}

	private void loadJar(String path) throws Exception
	{
		try {
			JarFile jar = new JarFile(path);
			Enumeration<JarEntry> entries = jar.entries();
			String main = null;
			while (entries.hasMoreElements()) {
				JarEntry entry = entries.nextElement();
				String name = entry.getName();
				if(name.equals("META-INF/MANIFEST.MF")){
					try (InputStream is = jar.getInputStream(entry)) {
						BufferedReader reader = new BufferedReader(new InputStreamReader(is));
						while(reader.ready()){
							String line = reader.readLine();
							if(line.startsWith("Main-Class")){
								main = line.split(":")[1].strip().replace(".", "/") + ".class";
							}
						}
					}
				}
				if (main != null){
					if(name.endsWith(main)){
						ClassData data = new ClassData(new DataInputStream(jar.getInputStream(entry)));
						ByteCode.cp = data.getConstantPool();
						for(MethodData method:data.getMethodData()){
							if("main".equals(method.getName())){
								byte[] code = method.getCode().getBytecode();
								for(int i = 0; i < code.length; i++){
									cpu.code(i, code[i]);
								}
							}
						}
						break;
					}
				}
			}
		} catch (IOException ex) {
			throw new Exception("Failed to load JAR " + path + ": " + ex.getMessage(), ex);
		}
	}

	private void loadJll(String path) throws Exception
	{
		try {
			ExtendedDataInputStream stream = new ExtendedDataInputStream(new FileInputStream(path));
			CodeFile file = new CodeFile(null, null);
			java.util.ArrayList<CompiledClass> allClasses = file.read(stream);
			file.size();
			mainloop: for(CompiledClass clazz:allClasses){
				for(CompiledMethod method:clazz.getMethods()){
					byte[] code = method.getCode();
					if(code == null) continue;
					for(int i = 0; i < code.length; i++){
						cpu.code(i, code[i]);
					}
					break mainloop;
				}
			}
		} catch (Exception ex) {
			throw new Exception("Failed to load JLL file " + path + ": " + ex.getMessage(), ex);
		}
	}

	/** Points the Code view at a newly loaded program: its address range, and where it starts. */
	private void showLoadedCode()
	{
		code.setCpu(cpu);
		// firmware starts at its app's entry, not at 0
		code.setAddress(cpu.isCodeAt(cpu.pc()) ? cpu.pc() & ~0xf : 0);
	}

	/** The RISC-V CPU runs a program as soon as it is loaded, as if Go were pressed. */
	private void startAfterLoad()
	{
		if (cpu instanceof jCPU.RiscV.CPU && actionDebugGo.isEnabled()) {
			// after the panels have shown the loaded code
			SwingUtilities.invokeLater(() -> actionDebugGo.actionPerformed(
					new ActionEvent(GUI.this, ActionEvent.ACTION_PERFORMED, "Go")));
		}
	}

	private void performFileOpen()
	{
		try{
			if (fc == null)
			{
				fc = new JFileChooser();
				fc.setCurrentDirectory(new File("."));
			}
			if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
			{
				String path = fc.getSelectedFile().getCanonicalPath();
				tryLoadFile(path);
				// Refresh code panel size and reset view to address 0 BEFORE updating display
				showLoadedCode();
				code.revalidate();
				updatePanel(true);
				code.repaint();
				messages("Loaded: " + path + "  code size=" + cpu.getCodeSize());
				// Populate plain text view for JS and NASM
				if (cpu instanceof jCPU.js.Interpreter || cpu.getClass().getName().contains("nasm")){
					updateCodeText();
				}
				startAfterLoad();
			}
		} catch (FileNotFoundException ex) {
			showError("File not found: " + ex.getMessage(), ex);
		} catch (IllegalArgumentException ex) {
			showError(ex.getMessage(), ex);
		} catch (Exception ex) {
			showError("Failed to load file: " + ex.getMessage(), ex);
		}
	}

	private void tryLoadFile(String path) throws Exception
	{
		String lower = path.toLowerCase();
		if (lower.endsWith(".hex") || lower.endsWith(".json")) {
			loadHex(path);
		} else if (lower.endsWith(".bin") || lower.endsWith(".img") || !path.contains(".")) {
			if (cpu == null) {
				throw new IllegalArgumentException("No CPU selected. Choose a CPU from the CPU menu first.");
			}
			try {
				loadRawBin(path);
			} catch (Exception ex) {
				messages("Raw binary load failed: " + ex.getMessage() + ". Trying ELF...");
				try {
					loadBin(path);
				} catch (Exception ex2) {
					throw ex2;
				}
			}
		} else if (lower.endsWith(".class")) {
			loadClass(path);
		} else if (lower.endsWith(".jar")) {
			loadJar(path);
		} else if (lower.endsWith(".jll")) {
			loadJll(path);
		} else if (lower.endsWith(".fd")) {
			if (!(cpu instanceof jCPU.x86.CPU x86Cpu)) {
				throw new IllegalArgumentException("OVMF.fd can only be loaded into the x86 CPU (jCPU.x86.CPU). Select it from the CPU menu first.");
			}
			int size = x86Cpu.loadOvmf(path);
			if (size < 0) {
				throw new IOException("Failed to load OVMF.fd: " + path);
			}
			// Reset vector is 16 bytes below the top of physical memory.
			x86Cpu.setPC(x86Cpu.getOvmfResetVector());
			showX86BootAddress(x86Cpu);
			messages("Loaded OVMF.fd: " + size + " bytes ending at 0x"
					+ Integer.toHexString(x86Cpu.getOvmfResetVector() + 16)
					+ ". PC set to reset vector 0x"
					+ Integer.toHexString(x86Cpu.getOvmfResetVector())
					+ ". Click Go to start.");
		} else {
			String ext = path.contains(".") ? path.substring(path.lastIndexOf(".")) : "(no extension)";
			throw new IllegalArgumentException("Unsupported file format: " + ext +
				". Supported: .hex, .json, .bin, .img, .class, .jar, .jll");
		}
	}

	/**
	 * Attempt to mount a FAT12/FAT16/FAT32 filesystem from the attached disk
	 * image and report what was found.  Floppy disk images are typically FAT12.
	 */
	private void reportDiskFat(jCPU.x86.CPU x86Cpu, String path)
	{
		try {
			X86IdeController ide = x86Cpu.getIdeController();
			X86IdeDevice master = ide.getMaster();
			if (master == null) {
				messages("Disk attached: " + path + " (no FAT scan possible)");
				return;
			}
			X86FatFileSystem fs = new X86FatFileSystem(lba -> {
				byte[] buf = new byte[512];
				master.readSector(lba, buf);
				return buf;
			});
			if (fs.mount(0)) {
				messages("Disk attached: " + path + " -- FAT" + fs.getFatType()
						+ " filesystem detected at LBA 0");
			} else {
				messages("Disk attached: " + path + " -- no FAT boot sector found at LBA 0");
			}
		} catch (Exception ex) {
			messages("Disk attached: " + path + " (FAT scan failed: " + ex.getMessage() + ")");
		}
	}

	JMenu createMenuFile()
	{
		actionFileLoad = new AbstractAction("Load...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				performFileOpen();
			}
		};
		addIcon(actionFileLoad, "load.gif");

		actionFileExit = new AbstractAction("Exit")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				System.exit(0);
			}
		};
		addIcon(actionFileExit, "exit.gif");

		JMenu menu = new JMenu("File");
		addIcon(menu, "file.gif");

		addKey(menu.add(actionFileLoad), KeyEvent.VK_L);
		addKey(menu.add(actionFileExit), KeyEvent.VK_X);

		menu.addSeparator();

		JMenu importMenu = new JMenu("Import");
		addIcon(importMenu, "file.gif");

		AbstractAction importBin = new AbstractAction("ELF Binary...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try{
					if (fc == null)
					{
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
					{
						String path = fc.getSelectedFile().getCanonicalPath();
						try {
							loadBin(path);
						} catch (IOException ex) {
							messages("ELF load failed: " + ex.getMessage() + ". Trying raw binary...");
							loadRawBin(path);
						}
						showLoadedCode();
						updatePanel(true);
						startAfterLoad();
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to load binary: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importBin);

		AbstractAction importOvmf = new AbstractAction("OVMF Firmware...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try{
					if (!(cpu instanceof jCPU.x86.CPU x86Cpu)) {
						showError("OVMF firmware requires the x86 CPU. Select it from the CPU menu first.", null);
						return;
					}
					if (fc == null)
					{
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
					{
						String path = fc.getSelectedFile().getCanonicalPath();
						int size = x86Cpu.loadOvmf(path);
						if (size < 0) {
							throw new IOException("Failed to load OVMF firmware: " + path);
						}
						x86Cpu.setPC(x86Cpu.getOvmfResetVector());
						messages("Loaded OVMF firmware: " + size + " bytes. PC set to 0x" +
								Integer.toHexString(x86Cpu.getOvmfResetVector()) +
								" (reset vector at top of RAM). Click Go to start.");
						updatePanel(true);
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to load OVMF firmware: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importOvmf);

		AbstractAction importClass = new AbstractAction("Java Class...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try{
					if (fc == null)
					{
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
					{
						String path = fc.getSelectedFile().getCanonicalPath();
						loadClass(path);
						updatePanel(true);
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to load Java class: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importClass);

		AbstractAction importJar = new AbstractAction("JAR...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try{
					if (fc == null)
					{
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
					{
						String path = fc.getSelectedFile().getCanonicalPath();
						loadJar(path);
						updatePanel(true);
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to load JAR: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importJar);

		AbstractAction importJll = new AbstractAction("JLL...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try{
					if (fc == null)
					{
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION)
					{
						String path = fc.getSelectedFile().getCanonicalPath();
						loadJll(path);
						updatePanel(true);
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to load JLL: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importJll);

		AbstractAction importDisk = new AbstractAction("Disk Image...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				boolean isArm = cpu instanceof jCPU.arm.CPU;
				if (!isArm && !(cpu instanceof jCPU.x86.CPU)) {
					showError("Disk image loading is only available for the x86 and ARM CPUs.", null);
					return;
				}
				try {
					if (fc == null) {
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION) {
						String path = fc.getSelectedFile().getCanonicalPath();
						if (cpu instanceof jCPU.arm.CPU) {
							int kernelSize = jCPU.arm.Pi2.loadDiskImageInto((jCPU.arm.CPU) method(), path);
							updatePanel(true);
							showLoadedCode();
							messages("ARM disk image loaded: " + path + " (kernel7.img, "
									+ kernelSize + " bytes). PC set to 0. Click Go to start execution.");
							return;
						}
						jCPU.x86.CPU x86Cpu = (jCPU.x86.CPU) cpu;
						x86Cpu.attachDiskImage(path);
						updatePanel(true);
						reportDiskFat(x86Cpu, path);
                                                long entryPoint = x86Cpu.uefiBoot();
                                                if (entryPoint != 0) {
                                                        if (x86Cpu.isLongMode()) {
                                                                x86Cpu.setPC64(entryPoint);
                                                        } else {
                                                                x86Cpu.setPC((int) entryPoint);
                                                        }
                                                        showX86BootAddress(x86Cpu);
                                                        messages("UEFI boot: entry point at 0x" + Long.toHexString(entryPoint)
                                                                        + ". PC set. Click Go to start execution.");
                                                } else {
                                                        messages("UEFI boot: no bootable EFI application found on attached disk image.");
                                                }
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to attach disk image: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importDisk);

		AbstractAction importFloppy = new AbstractAction("Floppy Image...")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (!(cpu instanceof jCPU.x86.CPU x86Cpu)) {
					showError("Floppy disk loading is only available for the x86 CPU.", null);
					return;
				}
				try {
					if (fc == null) {
						fc = new JFileChooser();
						fc.setCurrentDirectory(new File("."));
					}
					if (fc.showOpenDialog(GUI.this) == JFileChooser.APPROVE_OPTION) {
						String path = fc.getSelectedFile().getCanonicalPath();
						x86Cpu.attachFloppyImage(path);
						updatePanel(true);
						reportDiskFat(x86Cpu, path);
                                                boolean ok = x86Cpu.floppyBoot();
                                                if (ok) {
                                                        x86Cpu.setPC(0x7C00);
                                                        showX86BootAddress(x86Cpu);
                                                        messages("Floppy boot: boot sector loaded at 0x7C00, DL=0x00. PC set to 0x7C00. Click Go to start.");
                                                } else {
                                                        messages("Floppy boot: no bootable 0x55AA sector found on attached floppy image.");
                                                }
					}
				} catch (FileNotFoundException ex) {
					showError("File not found", ex);
				} catch (Exception ex) {
					showError("Failed to attach floppy image: " + ex.getMessage(), ex);
				}
			}
		};
		importMenu.add(importFloppy);

		menu.add(importMenu);
		menu.addSeparator();

		JMenuItem settings = new JMenuItem("CPU Preferences...");
		settings.addActionListener((ActionEvent e) -> {
			showCpuPreferences();
		});
		menu.add(settings);

		menu.setMnemonic('F');

		return menu;
	}

	private void showCpuPreferences()
	{
		java.util.List<String> cpus = readCpuConfig();
		DefaultListModel<String> model = new DefaultListModel<>();
		for (String cpu : cpus){
			model.addElement(cpu);
		}

		JList<String> list = new JList<>(model);
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		JScrollPane listScroll = new JScrollPane(list);

		JPanel buttonPanel = new JPanel();
		JButton addBtn = new JButton("Add");
		JButton removeBtn = new JButton("Remove");
		JButton upBtn = new JButton("Up");
		JButton downBtn = new JButton("Down");
		buttonPanel.add(addBtn);
		buttonPanel.add(removeBtn);
		buttonPanel.add(upBtn);
		buttonPanel.add(downBtn);

		addBtn.addActionListener((ActionEvent e) -> {
			String input = JOptionPane.showInputDialog(GUI.this, "Enter CPU class name:", "Add CPU", JOptionPane.PLAIN_MESSAGE);
			if (input != null && !input.trim().isEmpty()){
				model.addElement(input.trim());
			}
		});

		removeBtn.addActionListener((ActionEvent e) -> {
			int idx = list.getSelectedIndex();
			if (idx >= 0){
				model.remove(idx);
			}
		});

		upBtn.addActionListener((ActionEvent e) -> {
			int idx = list.getSelectedIndex();
			if (idx > 0){
				String item = model.remove(idx);
				model.add(idx - 1, item);
				list.setSelectedIndex(idx - 1);
			}
		});

		downBtn.addActionListener((ActionEvent e) -> {
			int idx = list.getSelectedIndex();
			if (idx >= 0 && idx < model.getSize() - 1){
				String item = model.remove(idx);
				model.add(idx + 1, item);
				list.setSelectedIndex(idx + 1);
			}
		});

		JPanel prefsPanel = new JPanel(new BorderLayout());
		prefsPanel.add(listScroll, BorderLayout.CENTER);
		prefsPanel.add(buttonPanel, BorderLayout.SOUTH);

		int result = JOptionPane.showConfirmDialog(GUI.this, prefsPanel, "CPU Preferences", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);

		if (result == JOptionPane.OK_OPTION){
			java.util.List<String> updated = new java.util.ArrayList<>();
			for (int i = 0; i < model.getSize(); i++){
				updated.add(model.get(i));
			}
			writeCpuConfig(updated);

			menuCpu.removeAll();
			ButtonGroup buttonGroup = new ButtonGroup();
			first = null;
			for (String cpu : updated){
				createMenuCpuLine(menuCpu, buttonGroup, cpu);
			}
			menuCpu.revalidate();
			menuCpu.repaint();
		}
	}

	void performTree(String title, JTree tree)
	{
		class MyRenderer extends DefaultTreeCellRenderer
		{
			@Override
			public Component getTreeCellRendererComponent(JTree tree,
				Object value,
				boolean selected,
				boolean expanded,
				boolean leaf,
				int row,
				boolean hasFocus)
			{
				super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);

				Font font = getFont();

				if (font != null)
				{
					font = new Font("Monospaced", font.getStyle(), font.getSize());
					setFont(font);
				}

				return this;
			}

		}

		tree.setCellRenderer(new MyRenderer());
		Dimension size = getPreferredSize();
		size.width = size.width * 2 / 3;
		size.height = size.height * 2 / 3;

		JScrollPane sc = new JScrollPane(tree);

		sc.setPreferredSize(size);

		JPanel content = new JPanel(new BorderLayout());
		content.add(sc, BorderLayout.CENTER);

		JPanel buttonPanel = new JPanel();
		JButton copyBtn = new JButton("Copy to Clipboard");
		JButton csvBtn = new JButton("Export CSV");
		buttonPanel.add(copyBtn);
		buttonPanel.add(csvBtn);
		content.add(buttonPanel, BorderLayout.SOUTH);

		copyBtn.addActionListener((ActionEvent e) -> {
			StringBuilder sb = new StringBuilder();
			appendNode(tree, (DefaultMutableTreeNode)tree.getModel().getRoot(), sb, 0);
			StringSelection selection = new StringSelection(sb.toString());
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, null);
		});

		csvBtn.addActionListener((ActionEvent e) -> {
			try{
				JFileChooser csvChooser = new JFileChooser();
				csvChooser.setSelectedFile(new File(title.replaceAll(" ", "_") + ".csv"));
				if (csvChooser.showSaveDialog(GUI.this) == JFileChooser.APPROVE_OPTION){
					String csvPath = csvChooser.getSelectedFile().getCanonicalPath();
					try (PrintWriter pw = new PrintWriter(new FileWriter(csvPath))){
						exportTreeToCsv(tree, (DefaultMutableTreeNode)tree.getModel().getRoot(), pw, 0);
					}
					messages("Exported to " + csvPath);
				}
			} catch (HeadlessException | IOException ex) {
				messages(ex);
			}
		});

		JDialog d = new JDialog(this, title, true);
		Point p = getLocation();
		p.x += size.width / 10;
		p.y += size.height / 10;
		d.setLocation(p);
		d.setContentPane(content);
		d.pack();
		d.setVisible(true);
	}

	private void appendNode(JTree tree, DefaultMutableTreeNode node, StringBuilder sb, int depth)
	{
		for (int i = 0; i < depth; i++){
			sb.append("  ");
		}
		sb.append(node.getUserObject());
		sb.append("\n");
		for (int i = 0; i < node.getChildCount(); i++){
			appendNode(tree, (DefaultMutableTreeNode)node.getChildAt(i), sb, depth + 1);
		}
	}

	private void exportTreeToCsv(JTree tree, DefaultMutableTreeNode node, PrintWriter pw, int depth)
	{
		StringBuilder line = new StringBuilder();
		for (int i = 0; i < depth; i++){
			line.append(",");
		}
		line.append(node.getUserObject());
		if (depth > 0){
			String prefix = "";
			for (int i = 0; i < depth; i++){
				prefix += ",";
			}
			pw.println(prefix + node.getUserObject());
		} else {
			pw.println("Level " + depth + "," + node.getUserObject());
		}
		for (int i = 0; i < node.getChildCount(); i++){
			exportTreeToCsv(tree, (DefaultMutableTreeNode)node.getChildAt(i), pw, depth + 1);
		}
	}

	void performInterrupt()
	{
		SortedLong sl = new SortedLong();

		for (int i = 0 ; i < cpu.getInterruptCount() ; i++)
		{
			InterruptStatistic is = cpu.getInterruptAt(i);
			long counter = is.getCounter();
			sl.put(counter, is.toString());
		}

		performTree("Interrupt", sl.createTree());
	}

	void performProfile()
	{
		SortedLong sl = new SortedLong();
		for (int i = 0 ; i < codeScanSize() ; i++)
		{
			long counter = cpu.getExecutionCounter(i);
			if (counter > 0)
			{
				sl.put(counter, cpu.getDecodeAt(i));
			}
		}

		performTree("Profiling", sl.createTree());
	}

	void performStatistics()
	{
		SortedLong sl = new SortedLong();
		for (int i = 0 ; i < 256 ; i ++)
		{
			long counter = cpu.getOpcodeCounter(i);
			if (counter > 0)
			{
				sl.put(counter, cpu.getOpcodeDescription(i));
			}
		}

		performTree("Statistics", sl.createTree());
	}

	JMenu createMenuTools()
	{
		actionToolsProfile = new AbstractAction("Profile")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				performProfile();
			}

		};

		actionToolsStatistics = new AbstractAction("Statistics")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				performStatistics();
			}
		};

		actionToolsInterrupt = new AbstractAction("Interrupt")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				performInterrupt();
			}
		};


		JMenu menu = new JMenu("Tools");
		addIcon(menu, "tools.gif");

		addKey(menu.add(actionToolsProfile), KeyEvent.VK_P);
		menu.add(actionToolsInterrupt);
		addKey(menu.add(actionToolsStatistics), KeyEvent.VK_C);

		menu.setMnemonic('T');

		return menu;
	}


	JMenu createMenuDebug()
	{
		actionDebugErase = new AbstractAction("Erase")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				erase();
				updatePanel(true);
			}
		};
		addIcon(actionDebugErase, "erase.gif");

		actionDebugReset = new AbstractAction("Reset")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				reset();
				updatePanel(false);
			}
		};
		addIcon(actionDebugReset, "reset.gif");

		// Pause: a running Go stops after the current instruction, and the
		// views show where it stopped; Go, Step or Jump carry on.
		actionDebugStop = new AbstractAction("Pause")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				try
				{
					if (cpu != null){
						cpu.stopSimulation();
					}
					if (thread != null){
						thread.interrupt();
					}
				} catch (Exception ex) {
					Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
				}

			}
		};

		actionDebugStop.putValue(Action.SMALL_ICON, pauseIcon(getIcon("stop.gif")));
		actionDebugStop.putValue(Action.SHORT_DESCRIPTION, "Pause");

		actionDebugTrace = new AbstractAction("Step")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				try
				{
					if (cpu instanceof jCPU.js.Interpreter jsVm && jsVm.pc() < 0) {
						jsVm.loadSource(codeText.getText());
					}
					cpu.step();
					updatePanel(false);
					updateStatusBar();
				} catch (Exception ex) {
					showError("Failed to execute step: " + ex.getMessage(), ex);
				}
			}
		};
		addIcon(actionDebugTrace, "step.gif");

		actionDebugGo = new AbstractAction("Go")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (cpu instanceof jCPU.js.Interpreter jsVm) {
					try {
						jsVm.loadSource(codeText.getText());
					} catch (Exception ex) {
						showError("Failed to load JavaScript source: " + ex.getMessage(), ex);
						return;
					}
				}
				thread = new Thread(() -> {
					messages("Simulating ....");
					try
					{
						cpu.go(-1);
					} catch (InterruptedException ex) {
						// Normal stop, not an error
					} catch (Exception ex) {
						GUI.this.showError("Simulation failed at pc " + Hex.bin2dword(cpu.pc()) + ": " + ex, ex);
					}


					SwingUtilities.invokeLater(() -> {
						emulation(false);
						if (cpu instanceof jCPU.js.Interpreter jsVmOut) {
							String out = jsVmOut.readOut();
							if (out != null && !out.isEmpty()) messages(out);
						}
					});
				});

				emulation(true);

				thread.start();

			}
		};

		addIcon(actionDebugGo, "play.gif");

		actionDebugStep = new AbstractAction("Jump")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (!cpu.supportsStepOver()) {
					messages("Jump is not implemented for this CPU. Use Step instead.");
					return;
				}
				thread = new Thread(() -> {
					messages("Emulating ....");
					try
					{
						cpu.pass();
					} catch (InterruptedException ex) {
						// Normal stop, not an error
					} catch (Exception ex) {
						GUI.this.showError("Jump failed: " + ex.getMessage(), ex);
					}

					SwingUtilities.invokeLater(() -> {
						emulation(false);
					});
				});

				emulation(true);

				thread.start();
			}


		};
		addIcon(actionDebugStep, "stepinto.gif");

		JMenu menu = new JMenu("Debug");
		addIcon(menu, "debug.gif");

		addKey(menu.add(actionDebugTrace), KeyEvent.VK_I);
		addKey(menu.add(actionDebugStep), KeyEvent.VK_J);
		addKey(menu.add(actionDebugReset), KeyEvent.VK_R);
		addKey(menu.add(actionDebugGo), KeyEvent.VK_G);
		addKey(menu.add(actionDebugStop), KeyEvent.VK_S);
		addKey(menu.add(actionDebugErase), KeyEvent.VK_E);

		AbstractAction actionDebugTraceExec = new AbstractAction("Trace Execution")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (cpu instanceof jCPU.x86.CPU x86Cpu)
				{
					boolean next = !x86Cpu.isTraceExecution();
					x86Cpu.setTraceExecution(next);
					messages("Execution tracing " + (next ? "enabled" : "disabled"));
				}
				else
				{
					showError("Execution tracing is only available for the x86 CPU.", null);
				}
			}
		};
		menu.add(actionDebugTraceExec);

		AbstractAction actionDebugDumpRegs = new AbstractAction("Dump Registers")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (cpu instanceof jCPU.x86.CPU x86Cpu)
				{
					x86Cpu.dumpRegisters();
				}
				else
				{
					showError("Register dump is only available for the x86 CPU.", null);
				}
			}
		};
		menu.add(actionDebugDumpRegs);

		AbstractAction actionDebugUefiBoot = new AbstractAction("UEFI Boot")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (!(cpu instanceof jCPU.x86.CPU x86Cpu)) {
					showError("UEFI boot is only available for the x86 CPU.", null);
					return;
				}
				try {
					long entryPoint = x86Cpu.uefiBoot();
					if (entryPoint != 0) {
						if (x86Cpu.isLongMode()) {
							x86Cpu.setPC64(entryPoint);
						} else {
							x86Cpu.setPC((int) entryPoint);
						}
						showX86BootAddress(x86Cpu);
						messages("UEFI boot: entry point at 0x" + Long.toHexString(entryPoint)
								+ ". PC set. Click Go to start execution.");
					} else {
						messages("UEFI boot: no bootable EFI application found on attached disk image.");
					}
				} catch (Exception ex) {
					showError("UEFI boot failed: " + ex.getMessage(), ex);
				}
			}
		};
		//menu.add(actionDebugUefiBoot);

		AbstractAction actionDebugFloppyBoot = new AbstractAction("Floppy Boot")
		{
			@Override
			public void actionPerformed(ActionEvent e)
			{
				if (cpu == null) {
					showError("No simulator loaded. Select a CPU from the CPU menu first.", null);
					return;
				}
				if (!(cpu instanceof jCPU.x86.CPU x86Cpu)) {
					showError("Floppy boot is only available for the x86 CPU.", null);
					return;
				}
				try {
					boolean ok = x86Cpu.floppyBoot();
					if (ok) {
						x86Cpu.setPC(0x7C00);
						showX86BootAddress(x86Cpu);
						messages("Floppy boot: boot sector loaded at 0x7C00, DL=0x00. PC set to 0x7C00. Click Go to start.");
					} else {
						messages("Floppy boot: no bootable 0x55AA sector found on attached floppy image.");
					}
				} catch (Exception ex) {
					showError("Floppy boot failed: " + ex.getMessage(), ex);
				}
			}
		};
		//menu.add(actionDebugFloppyBoot);

		menu.setMnemonic('D');

		return menu;
	}

	static public void main(String argv[])
	{
		try {
			// Parse command-line arguments for auto-loading.
			//   --floppy <path>   Auto-attach a floppy disk image after CPU selection.
			//   --ovmf <path>     Auto-load OVMF firmware after CPU selection.
			String floppyPath = null;
			String ovmfPath = null;
			String floppyBootPath = null;
			String hddUefiBootPath = null;
			for (int i = 0; i < argv.length; i++) {
				if ("--floppy".equals(argv[i]) && i + 1 < argv.length) {
					floppyPath = argv[++i];
				} else if ("--ovmf".equals(argv[i]) && i + 1 < argv.length) {
					ovmfPath = argv[++i];
			} else if ("--floppy-boot".equals(argv[i]) && i + 1 < argv.length) {
				floppyBootPath = argv[++i];
			} else if ("--hdd-uefi-boot".equals(argv[i]) && i + 1 < argv.length) {
				hddUefiBootPath = argv[++i];
				}
			}

			// Set before the GUI exists: its constructor loads the CPU, which uses them.
			autoFloppyPath = floppyPath;
			autoOvmfPath = ovmfPath;
			autoFloppyBootPath = floppyBootPath;
			autoHddUefiBootPath = hddUefiBootPath;
			GUI j51 = new GUI();
			j51.updatePanel(true);
			j51.pack();
			j51.setVisible(true);
			j51.requestFocus();
		} catch (Exception ex) {
			Logger.getLogger(GUI.class.getName()).log(Level.SEVERE, null, ex);
			System.exit(1);
		}
	}

	private void showX86BootAddress(jCPU.x86.CPU x86Cpu)
	{
		int address = (int) x86Cpu.getPC64();
		SwingUtilities.invokeLater(() -> {
			code.setWideAddresses(true);
			code.setAddress(address);
			assembly.setStartAddress(address);
			updatePanel(true);
		});
	}

	public void updatePanel(boolean force)
	{
		if (cpu == null){
			return;
		}

		for (int i = 0 ; i < panels.size() ; i++){
			panels.get(i).update(force);
		}
	}
}
