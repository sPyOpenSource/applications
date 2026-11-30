# x86 CODE View Boot Entry Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the GUI CODE hex panel and assembler pane start at the current x86 PC after OVMF, UEFI PE, or floppy boot, and make them display real simulated memory at full 32-bit addresses.

**Architecture:** `jCPU.x86.CPU` becomes the code-byte source by reading `X86Core` memory. `JData`/`JCode` gain an opt-in wide-address mode for 8-hex-digit labels and base fields. `JAssembly` gains an explicit disassembly start address. `GUI` uses one helper to reposition both views to the current x86 PC after every boot action.

**Tech Stack:** Java 17+, Swing, JUnit 4.13.2, direct `javac`/`jar` (no Ant).

## Global Constraints

- Use `/opt/homebrew/opt/openjdk/bin/java`, `javac`, and `jar` (`export PATH=/opt/homebrew/opt/openjdk/bin:$PATH`).
- Do **not** run `ant compile` or `ant test-compile`; CopyLibs is missing and Ant regenerates NetBeans project XML.
- Preserve these pre-existing worktree modifications; do not stage, restore, or overwrite them:
  - `Simulator/build/built-jar.properties`
  - `Simulator/nbproject/build-impl.xml`
  - `Simulator/nbproject/genfiles.properties`
  - `assets/dist/assets.jar`
  - `assets/nbproject/build-impl.xml`
  - `assets/nbproject/genfiles.properties`
  - `assets/nbproject/project.properties`
  - `ifOS/dist/ifOS.jar`
  - `ifOS/nbproject/build-impl.xml`
  - `ifOS/nbproject/genfiles.properties`
  - `ifOS/src/java/lang/invoke/BoundMethodHandle.java`
  - `ifOS/src/java/lang/invoke/DelegatingMethodHandle.java`
  - staged deletion `ifOS/src/java/lang/invoke/MethodHandle.java`
- Preserve these pre-existing uncommitted hunks when staging files:
  - `Simulator/src/j51/swing/JAssembly.java`: two whitespace-only changes (`new Renderer()` spacing and `add(sc, g)` spacing).
  - `Simulator/src/jCPU/GUI.java`: the two commented-out `menu.add(actionDebug*Boot)` lines.
- Keep wide-address mode opt-in; non-x86 CPUs must keep the existing 16-bit CODE view.
- The known baseline failure `X86CoreTest.testRegisterConstantsAndAccess` (`expected:<8> but was:<100>`) is unrelated and must remain the only full-suite failure.

---

### Task 1: Expose x86 memory as GUI code

**Files:**
- Modify: `Simulator/src/jCPU/x86/CPU.java`
- Create: `Simulator/test/jCPU/x86/CPUCodeViewTest.java`

**Interfaces:**
- Consumes: `X86Core.readMem8(int)`, `X86Core.getMemSize()`, `X86Core.writeMem8(int, int)`.
- Produces:
  - `jCPU.x86.CPU.code(int address)` → `int`
  - `jCPU.x86.CPU.getCodeSize()` → `int`

- [ ] **Step 1: Write the failing test**

Create `Simulator/test/jCPU/x86/CPUCodeViewTest.java` with exactly:

```java
package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class CPUCodeViewTest
{
    @Test
    public void testCodeReadsLiveSimulatedMemory() throws Exception
    {
        CPU cpu = new CPU();
        try {
            int address = 0x01120000;
            cpu.getCore().writeMem8(address, 0x5A);

            assertEquals(0x5A, cpu.code(address));
            assertEquals(cpu.getCore().getMemSize(), cpu.getCodeSize());
            assertEquals(0, cpu.code(-1));
            assertEquals(0, cpu.code(cpu.getCodeSize()));
        } finally {
            cpu.stopSimulation();
        }
    }
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp "$CP" -d build/test/classes test/jCPU/x86/CPUCodeViewTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore jCPU.x86.CPUCodeViewTest
```

Expected: FAIL because inherited `code()` and `getCodeSize()` return `0`.

- [ ] **Step 3: Add the overrides**

In `Simulator/src/jCPU/x86/CPU.java`, insert immediately after `getCore()`:

```java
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
```

- [ ] **Step 4: Run the test and verify it passes**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp build/classes -d build/classes src/jCPU/x86/CPU.java
javac -nowarn -cp "$CP" -d build/test/classes test/jCPU/x86/CPUCodeViewTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore jCPU.x86.CPUCodeViewTest
```

Expected: `OK (1 test)`.

- [ ] **Step 5: Commit**

```sh
git add Simulator/src/jCPU/x86/CPU.java Simulator/test/jCPU/x86/CPUCodeViewTest.java
git commit -m "x86: expose simulated memory to GUI code views"
```

---

### Task 2: Make hex fields 8-digit capable

**Files:**
- Modify: `Simulator/src/j51/swing/JHexField.java`
- Create: `Simulator/test/j51/swing/JHexFieldTest.java`

**Interfaces:**
- Consumes: `Hex.bin2word(int)`, `Hex.bin2dword(long)`, `Hex.bin2byte(int)`.
- Produces:
  - `JHexField.setValue(int)` supports lengths `4` and `8`.
  - `JHexField.getValue()` tolerates left-padding spaces.

- [ ] **Step 1: Write the failing tests**

Create `Simulator/test/j51/swing/JHexFieldTest.java` with exactly:

```java
package j51.swing;

import org.junit.Test;
import static org.junit.Assert.*;

public class JHexFieldTest
{
    @Test
    public void testEightDigitFieldRoundTrips() throws Exception
    {
        JHexField field = new JHexField(8, true);
        field.setValue(0x01120000);
        assertEquals("01120000", field.getText());
        assertEquals(0x01120000, field.getValue());
    }

    @Test
    public void testFourDigitFieldStillWorks() throws Exception
    {
        JHexField field = new JHexField(4, false);
        field.setValue(0x7C00);
        assertEquals("7C00", field.getText());
        assertEquals(0x7C00, field.getValue());
    }
}
```

- [ ] **Step 2: Run the tests and verify they fail**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JHexFieldTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JHexFieldTest
```

Expected: FAIL; 8-digit `setValue()` emits only 2 digits padded with spaces, and `getValue()` rejects those spaces.

- [ ] **Step 3: Replace `getValue()` and `setValue()`**

In `Simulator/src/j51/swing/JHexField.java`, replace the existing `getValue()` and `setValue()` methods with:

```java
	public int getValue() throws Exception
	{
		String s = getText();
		if (s == null) {
			s = "";
		}
		s = s.trim();
		if (s.isEmpty()) {
			s = "0";
		}

		int value = 0;
		try
		{
			for (int i = 0 ; i < s.length() ; i++)
			{
				value = (value <<4) | Hex.getDigit(s,i);
			}
			setValue(value);
		}
		catch (Exception e)
		{
			setText("0");
		}
		return value;
	}

	public void setValue(int value)
	{
		String s;

		if (len == 4)
		{
			s = Hex.bin2word(value);
		} else if (len == 8) {
			s = Hex.bin2dword(value);
		} else {
			s = Hex.bin2byte(value);
		}

		String old = getText();

		if (old == null)
			old = "";

		if (!s.equals(old))
			super.setText(s);
	}
```

- [ ] **Step 4: Run the tests and verify they pass**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp build/classes -d build/classes src/j51/swing/JHexField.java
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JHexFieldTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JHexFieldTest
```

Expected: `OK (2 tests)`.

- [ ] **Step 5: Commit**

```sh
git add Simulator/src/j51/swing/JHexField.java Simulator/test/j51/swing/JHexFieldTest.java
git commit -m "swing: support 8-digit hex fields"
```

---

### Task 3: Add wide-address mode to CODE panel

**Files:**
- Modify: `Simulator/src/j51/swing/JData.java`
- Modify: `Simulator/src/j51/swing/JCode.java`
- Create: `Simulator/test/j51/swing/JCodeWideAddressTest.java`

**Interfaces:**
- Consumes: `JHexField`, `JHexWord`, `Hex.bin2dword(long)`.
- Produces:
  - `JData.setWideAddresses(boolean wide)` → `void`
  - `JCode.setWideAddresses(boolean wide)` → `void`
  - `JData.getAddressLabelText(int row)` → `String` (package-private, test accessor)
  - `JData.getBaseFieldLength()` → `int` (package-private, test accessor)

- [ ] **Step 1: Write the failing test**

Create `Simulator/test/j51/swing/JCodeWideAddressTest.java` with exactly:

```java
package j51.swing;

import org.junit.Test;
import static org.junit.Assert.*;

public class JCodeWideAddressTest
{
    @Test
    public void testWideModeUsesEightDigitAddresses()
    {
        JCode code = new JCode();
        code.setWideAddresses(true);
        code.setAddress(0x01120000);

        assertEquals("01120000", code.getAddressLabelText(0));
        assertEquals("01120010", code.getAddressLabelText(1));
        assertEquals(8, code.getBaseFieldLength());
    }

    @Test
    public void testDefaultModeStillUsesWordAddresses()
    {
        JCode code = new JCode();
        code.setAddress(0x7C00);

        assertEquals("7C00", code.getAddressLabelText(0));
        assertEquals(4, code.getBaseFieldLength());
    }
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JCodeWideAddressTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JCodeWideAddressTest
```

Expected: FAIL with `cannot find symbol` for `setWideAddresses`, `getAddressLabelText`, and `getBaseFieldLength`.

- [ ] **Step 3: Add imports and fields to `JData`**

Replace the import block of `Simulator/src/j51/swing/JData.java` with:

```java
import j51.util.Hex;
import java.awt.CardLayout;
import java.awt.GridBagConstraints;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import javax.swing.JLabel;
import javax.swing.JPanel;
```

Replace the field declarations at the top of `JData` with:

```java
	private int top, bottom, base, row;
	private boolean wideAddresses;
	protected JHexByte bytes[] = new JHexByte[16 * 16];
	private final JLabel address[] = new JLabel[16];
	private JHexField add;
	private JHexField addWord, addDword;
	private JPanel addPanel;
	private boolean scrollable = false;
	private JHexField jtop;
	private JHexField jtopWord, jtopDword;
	private JPanel jtopPanel;
```

- [ ] **Step 4: Replace the scrollable setup block in `JData`**

In the `JData` constructor, replace the whole `if (row > 16) { ... } else { ... }` block with:

```java
		row = (top - bottom) / 16;
		if (row > 16)
		{
			scrollable = true;
			row = 16;

			addPanel = new JPanel(new CardLayout());
			addWord = new JHexWord(true);
			addDword = new JHexField(8, true);
			addPanel.add(addWord, "word");
			addPanel.add(addDword, "dword");
			add = addWord;
			showAddressField();

			ActionListener baseChanged = (ActionEvent e) -> {
				try {
					int address1 = ((JHexField) e.getSource()).getValue();
					if (address1 < bottom) {
						address1 = bottom;
					}
					if (address1 > top - 256) {
						address1 = top - 256;
					}
					setAddress(address1);
				} catch (Exception ex) {
				}
			};
			addWord.addActionListener(baseChanged);
			addDword.addActionListener(baseChanged);

			add(new JLabel("Base"),g);
			g.gridx++;g.gridwidth = 3;
			add(addPanel,g);
			g.gridx += 3;
			add(new JLabel("Bottom"),g);
			g.gridx += 3;
			add(new JHexWord(bottom,true),g);
			g.gridx += 3;
			add(new JLabel("Top"),g);
			g.gridx += 3;
			jtopPanel = new JPanel(new CardLayout());
			jtopWord = new JHexWord(top - 1, true);
			jtopDword = new JHexField(8, true);
			jtopDword.setValue(top - 1);
			jtopPanel.add(jtopWord, "word");
			jtopPanel.add(jtopDword, "dword");
			jtop = jtopWord;
			showTopField();
			add(jtopPanel,g);

			g.gridy++;
		} else {
			add = null;
			addPanel = null;
			jtop = null;
			jtopPanel = null;
		}
```

- [ ] **Step 5: Add helpers, replace `setAddress()`/`setTop()`, and add test accessors**

After the constructor, add:

```java
	private void showAddressField()
	{
		if (addPanel == null) {
			return;
		}
		CardLayout layout = (CardLayout) addPanel.getLayout();
		layout.show(addPanel, wideAddresses ? "dword" : "word");
		add = wideAddresses ? addDword : addWord;
	}

	private void showTopField()
	{
		if (jtopPanel == null) {
			return;
		}
		CardLayout layout = (CardLayout) jtopPanel.getLayout();
		layout.show(jtopPanel, wideAddresses ? "dword" : "word");
		jtop = wideAddresses ? jtopDword : jtopWord;
	}

	public void setWideAddresses(boolean wide)
	{
		if (wideAddresses == wide) {
			return;
		}
		wideAddresses = wide;
		if (addPanel != null) {
			showAddressField();
			add.setValue(base);
		}
		if (jtopPanel != null) {
			showTopField();
			jtop.setValue(Math.max(0, top - 1));
		}
		setAddress(base);
	}

	String getAddressLabelText(int row)
	{
		return address[row].getText();
	}

	int getBaseFieldLength()
	{
		return add == null ? 0 : add.len;
	}
```

Replace `setAddress(int)` with:

```java
	public void setAddress(int base)
	{
		this.base = base;
		for (int i = 0; i < row; i++){
			address[i].setText(wideAddresses
					? Hex.bin2dword(base + 16 * i)
					: Hex.bin2word(base + 16 * i));
		}

		update(false);
	}
```

Replace `setTop(int)` with:

```java
	public void setTop(int top)
	{
		this.top = top;
		if (jtop != null) {
			jtop.setValue(Math.max(0, top - 1));
		}
	}
```

- [ ] **Step 6: Expose wide mode on `JCode`**

In `Simulator/src/j51/swing/JCode.java`, add this method before `getByte(int)`:

```java
        @Override
	public void setWideAddresses(boolean wide)
	{
		super.setWideAddresses(wide);
	}
```

- [ ] **Step 7: Run the tests and verify they pass**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp build/classes -d build/classes src/j51/swing/JHexField.java src/j51/swing/JData.java src/j51/swing/JCode.java
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JHexFieldTest.java test/j51/swing/JCodeWideAddressTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JHexFieldTest j51.swing.JCodeWideAddressTest
```

Expected: `OK (4 tests)`.

- [ ] **Step 8: Commit**

```sh
git add Simulator/src/j51/swing/JData.java Simulator/src/j51/swing/JCode.java Simulator/test/j51/swing/JCodeWideAddressTest.java
git commit -m "swing: add opt-in wide addresses to CODE panel"
```

---

### Task 4: Start disassembly at an explicit address

**Files:**
- Modify: `Simulator/src/j51/swing/JAssembly.java`
- Create: `Simulator/test/j51/swing/JAssemblyStartAddressTest.java`

**Interfaces:**
- Consumes: `iCPU.getCodeSize()`, `iCPU.getLengthAt(int)`, `iCPU.getDecodeAt(int)`, `iCPU.pc()`.
- Produces:
  - `JAssembly.setStartAddress(int address)` → `void`
  - `JAssembly.getFirstAddressText()` → `String` (package-private, test accessor)

- [ ] **Step 1: Write the failing test**

Create `Simulator/test/j51/swing/JAssemblyStartAddressTest.java` with exactly:

```java
package j51.swing;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class JAssemblyStartAddressTest
{
    @Test
    public void testDisassemblyStartsAtSuppliedAddress()
    {
        StubCpu cpu = new StubCpu(0x01120000);
        JAssembly assembly = new JAssembly();
        assembly.setCpu(cpu);
        assembly.setStartAddress(0x01120000);

        assertEquals("01120000", assembly.getFirstAddressText());
    }

    private static final class StubCpu implements iCPU
    {
        private final int pc;

        StubCpu(int pc)
        {
            this.pc = pc;
        }

        @Override
        public int pc()
        {
            return pc;
        }

        @Override
        public int getCodeSize()
        {
            return 0x01120010;
        }

        @Override
        public int getLengthAt(int address)
        {
            return 1;
        }

        @Override
        public String getDecodeAt(int address)
        {
            return "     NOP";
        }

        @Override
        public int step()
        {
            return 0;
        }

        @Override
        public void go(int address)
        {
        }
    }
}
```

- [ ] **Step 2: Run the test and verify it fails**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JAssemblyStartAddressTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JAssemblyStartAddressTest
```

Expected: FAIL with `cannot find symbol` for `setStartAddress` and `getFirstAddressText`.

- [ ] **Step 3: Add the start-address field and methods**

In `Simulator/src/j51/swing/JAssembly.java`, add this field next to the existing fields:

```java
	private int startAddress;
```

In `decode(int maxPc, int maxRow)`, replace only the empty-list branch:

```java
		if (pcs.size() == 0){
			pc = startAddress;
                } else {
```

After `setCpu(iCPU cpu)`, add:

```java
	public void setStartAddress(int address)
	{
		startAddress = Math.max(0, address);
		createTable();
		update(false);
	}

	String getFirstAddressText()
	{
		if (jt.getRowCount() == 0) {
			decode(-1, 0);
		}
		return (String) tm.getValueAt(0, 1);
	}
```

- [ ] **Step 4: Run the test and verify it passes**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp build/classes -d build/classes src/j51/swing/JAssembly.java
javac -nowarn -cp "$CP" -d build/test/classes test/j51/swing/JAssemblyStartAddressTest.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore j51.swing.JAssemblyStartAddressTest
```

Expected: `OK (1 test)`.

- [ ] **Step 5: Commit only the new hunks**

`Simulator/src/j51/swing/JAssembly.java` already has two unrelated whitespace-only modifications. Stage only the hunks that mention `startAddress`, `setStartAddress`, or `getFirstAddressText`; skip the `new Renderer()` and `add(sc, g)` whitespace hunks.

```sh
git add -p Simulator/src/j51/swing/JAssembly.java
git add Simulator/test/j51/swing/JAssemblyStartAddressTest.java
git commit -m "swing: allow assembler disassembly to start at PC"
```

---

### Task 5: Wire x86 boot actions to the views

**Files:**
- Modify: `Simulator/src/jCPU/GUI.java`

**Interfaces:**
- Consumes:
  - `JCode.setWideAddresses(boolean)`
  - `JCode.setAddress(int)`
  - `JAssembly.setStartAddress(int)`
  - `jCPU.x86.CPU.getPC64()`
- Produces:
  - `GUI.showX86BootAddress(jCPU.x86.CPU)` → `void` (private)

- [ ] **Step 1: Add the helper**

In `Simulator/src/jCPU/GUI.java`, add this private method immediately before `updatePanel(boolean force)`:

```java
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
```

- [ ] **Step 2: Enable/disable wide mode when a CPU is selected**

In `GUI.setCpu(String _name)`, immediately after `iCPU newCpu = (iCPU)c.newInstance();`, add:

```java
					SwingUtilities.invokeLater(() ->
							code.setWideAddresses(newCpu instanceof jCPU.x86.CPU));
```

- [ ] **Step 3: Call the helper after every x86 PC-setting action**

Add `showX86BootAddress(x86Cpu);` after each successful PC set below. Use the exact surrounding context:

```java
					x86Cpu.setPC(x86Cpu.getOvmfResetVector());
					showX86BootAddress(x86Cpu);
```

```java
					boolean ok = x86Cpu.floppyBoot();
					if (ok) {
						messages("Auto-booted floppy: PC jumped to 0x7C00");
						showX86BootAddress(x86Cpu);
					}
```

```java
						x86Cpu.setPC64(entryPoint);
						showX86BootAddress(x86Cpu);
```

```java
			x86Cpu.setPC(x86Cpu.getOvmfResetVector());
			showX86BootAddress(x86Cpu);
```

```java
                                                        if (x86Cpu.isLongMode()) {
                                                                x86Cpu.setPC64(entryPoint);
                                                        } else {
                                                                x86Cpu.setPC((int) entryPoint);
                                                        }
                                                        showX86BootAddress(x86Cpu);
```

```java
                                                        boolean ok = x86Cpu.floppyBoot();
                                                        if (ok) {
                                                                x86Cpu.setPC(0x7C00);
                                                                showX86BootAddress(x86Cpu);
```

```java
						if (x86Cpu.isLongMode()) {
							x86Cpu.setPC64(entryPoint);
						} else {
							x86Cpu.setPC((int) entryPoint);
						}
						showX86BootAddress(x86Cpu);
```

```java
					if (ok) {
						x86Cpu.setPC(0x7C00);
						showX86BootAddress(x86Cpu);
						messages("Floppy boot: boot sector loaded at 0x7C00, DL=0x00. PC set to 0x7C00. Click Go to start.");
```

In `GUI.setCpu(CPU cpu)`, add the helper after `updateTabs();`:

```java
		updateTabs();
		showX86BootAddress(cpu);
```

Do not add calls in the `else` branches for failed boots. Do not uncomment the debug menu entries.

- [ ] **Step 4: Compile all changed sources**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
javac -nowarn -cp build/classes -d build/classes \
  src/jCPU/x86/CPU.java \
  src/j51/swing/JHexField.java \
  src/j51/swing/JData.java \
  src/j51/swing/JCode.java \
  src/j51/swing/JAssembly.java \
  src/jCPU/GUI.java
```

Expected: no errors.

- [ ] **Step 5: Run the focused tests and full x86 suite**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
J=/Users/xuyi/.gradle/wrapper/dists/gradle-8.9-bin/90cnw93cvbtalezasaz0blq0a/gradle-8.9/lib
CP="build/classes:$J/junit-4.13.2.jar:$J/hamcrest-core-1.3.jar"
javac -nowarn -cp "$CP" -d build/test/classes \
  test/jCPU/x86/*.java test/jCPU/x86/boot/*.java test/j51/swing/*.java
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore \
  jCPU.x86.CPUCodeViewTest \
  j51.swing.JHexFieldTest \
  j51.swing.JCodeWideAddressTest \
  j51.swing.JAssemblyStartAddressTest
TESTS=$(cd build/test/classes && find jCPU/x86 j51/swing -name '*Test.class' ! -name '*$*' | sed 's#/#.#g; s#\.class$##' | grep -v NasmRegression)
java -cp "$CP:build/test/classes" org.junit.runner.JUnitCore $TESTS
```

Expected: focused tests pass. Full suite has exactly one failure: `X86CoreTest.testRegisterConstantsAndAccess` (`expected:<8> but was:<100>`).

- [ ] **Step 6: Rebuild `dist/Simulator.jar` locally**

Run:

```sh
cd Simulator
export PATH=/opt/homebrew/opt/openjdk/bin:$PATH
jar uf dist/Simulator.jar \
  -C build/classes jCPU/x86/CPU.class \
  -C build/classes j51/swing/JHexField.class \
  -C build/classes j51/swing/JData.class \
  -C build/classes j51/swing/JCode.class \
  -C build/classes j51/swing/JAssembly.class \
  -C build/classes jCPU/GUI.class
javap -c -p -cp dist/Simulator.jar jCPU.x86.CPU | grep -A6 'public int code'
```

Expected: `javap` shows `X86Core.readMem8`.

- [ ] **Step 7: Commit only the new GUI hunks**

`Simulator/src/jCPU/GUI.java` already has unrelated commented-out debug menu hunks. Stage only the helper, wide-mode toggle, and `showX86BootAddress(...)` call hunks; skip the two `menu.add(actionDebug*Boot)` comment hunks.

```sh
git add -p Simulator/src/jCPU/GUI.java
git commit -m "x86: show CODE and assembler at current boot PC"
```

---

### Final verification

- [ ] Confirm `git status --short` shows no new staged changes and none of the protected files were modified by this plan.
- [ ] Confirm the only full-suite failure is the known `X86CoreTest.testRegisterConstantsAndAccess` baseline.
- [ ] Launch the GUI from the rebuilt jar and verify after a UEFI disk boot that the CODE tab row labels show the 8-digit PE entry point and the assembler pane's first row address matches it.
