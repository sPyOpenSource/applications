# x86 CODE view starts at the boot entry point

Date: 2026-11-30

## Context

The `jCPU.x86.CPU` class extends `jx.disass.x86`, which relies on `iCPU.code()`
and `iCPU.getCodeSize()` to feed the GUI's CODE hex panel and assembler pane.
The x86 simulator does not override either method, so those views read the
interface defaults (`0`) instead of simulated physical memory.

After an x86 boot action the GUI sets the CPU PC correctly, but the CODE hex
panel remains based at address `0` and the assembler pane begins decoding at
address `0`. For UEFI disk boots the useful code is at the loaded PE entry
point (for example `0x0112xxxx`), which is outside the current 16-bit address
widgets.

## Goals

- Make the GUI CODE hex panel display real bytes from x86 simulated memory.
- After any x86 action that sets PC, position both the CODE hex panel and the
  assembler pane at the current PC:
  - OVMF-only load: reset vector.
  - UEFI PE disk boot: PE entry point.
  - Floppy boot: `0x7C00`.
- Support full 32-bit physical addresses in the x86 CODE hex panel without
  changing the display behaviour of other CPU architectures.

## Non-goals

- No change to x86 boot semantics, CPUID, PCI, IDE, VGA, or NIC behaviour.
- No new standalone code-view window.
- No long-mode (PE32+) disassembler rewrite; the existing `jx.disass.x86`
  decoder remains the disassembler used by the assembler pane.
- No Ant build; verification uses direct `javac` plus JUnit as in the current
  x86 workflow.
- No modification to protected or unrelated worktree files.

## Design

### 1. x86 CPU exposes memory as code

In `Simulator/src/jCPU/x86/CPU.java`:

- Override `code(int address)` to return `core.readMem8(address) & 0xFF`.
- Override `getCodeSize()` to return `core.getMemSize()`.
- Keep `setPC(int)` and `setPC64(long)` as the authoritative PC setters; no
  separate boot-address field is needed because the GUI reads the current PC
  immediately after setting it.

`X86Core.readMem8()` returns `0` for out-of-range addresses and
`X86Core.getMemSize()` reports the configured simulated RAM size, so no new
bounds handling is required.

### 2. Wide-address mode for the CODE hex panel

In `Simulator/src/j51/swing/JData.java` and
`Simulator/src/j51/swing/JCode.java`:

- Add an opt-in wide-address mode to `JData`, default `false`.
- When wide mode is enabled:
  - Row address labels use `Hex.bin2dword()` (8 hex digits).
  - The editable Base field uses an 8-hex-digit field.
  - `setAddress(int)` continues to accept an `int` address directly, so
    physical addresses such as `0x01120000` can be displayed.
- Keep the existing 4-hex-digit labels and 16-bit Base field for all existing
  users unless wide mode is explicitly enabled.
- `JCode` exposes a public method to enable wide-address mode.

No shared mutable state is introduced; wide mode is set while panels are
initialised for the x86 CPU.

### 3. Assembler start address

In `Simulator/src/j51/swing/JAssembly.java`:

- Add a public method to set the disassembly start address.
- Calling it clears the current row list and rebuilds the first rows from the
  supplied address rather than from `0`.
- Existing `update(boolean)` behaviour remains: decode forward from the last
  decoded address and scroll to the row matching the current CPU PC.
- The start-address setter is idempotent and safe to call after every boot
  action.

### 4. GUI wiring

In `Simulator/src/jCPU/GUI.java`:

- Add one helper that, after an x86 PC has been set:
  - reads the current `x86Cpu.pc()` value,
  - calls `code.setAddress(address)`,
  - calls `assembly.setStartAddress(address)`,
  - refreshes the panels.
- Call the helper after:
  - command-line auto-OVMF load,
  - command-line auto UEFI disk boot,
  - OVMF firmware import,
  - disk image import and UEFI boot,
  - floppy import and boot,
  - debug UEFI boot and debug floppy boot menu actions.
- Do not call it for failed boots or non-x86 CPUs.
- Preserve all existing uncommitted GUI modifications, including the commented
  debug menu entries.

## Error handling

- Out-of-range reads return `0` via `X86Core.readMem8()`.
- Failed UEFI/floppy boot paths leave the views unchanged because no new PC is
  established.
- Non-x86 CPUs never enter wide-address mode.
- If the assembler table is empty, existing row-selection guards prevent AWT
  exceptions.

## Tests

- `Simulator/test/jCPU/x86/CPUCodeViewTest.java`:
  - construct `jCPU.x86.CPU`,
  - write known bytes through `CPU.getCore().writeMem8()`,
  - assert `CPU.code(address)` returns those bytes,
  - assert `CPU.code(-1)` and `CPU.code(getCodeSize())` return `0`,
  - assert `getCodeSize()` equals the core memory size.
- Headless Swing test for wide-address `JCode`:
  - enable wide mode,
  - set a base above `0xFFFF`,
  - assert the row label text contains the full 8-digit address.
- Headless Swing test for `JAssembly`:
  - use a deterministic stub `iCPU`,
  - set start address to a non-zero value,
  - assert the first decoded PC is that address.
- Run the full x86 suite with direct `javac`/JUnit. The known unrelated
  `X86CoreTest.testRegisterConstantsAndAccess` failure remains the baseline.

## Files expected to change

- `Simulator/src/jCPU/x86/CPU.java`
- `Simulator/src/j51/swing/JData.java`
- `Simulator/src/j51/swing/JCode.java`
- `Simulator/src/j51/swing/JAssembly.java`
- `Simulator/src/jCPU/GUI.java`
- New tests under `Simulator/test/jCPU/x86/` and/or `Simulator/test/j51/swing/`

## Risks

- The existing x86 disassembler is primarily 32-bit; long-mode PE32+ entries may
  decode imperfectly. This change does not attempt to fix that.
- `JAssembly` decoding up to 1000 rows from a high address is bounded by
  `getCodeSize()`, which now returns simulated RAM size rather than `0`.
- Wide-address mode must stay opt-in to avoid changing 8051/RISC-V/JVM views.
