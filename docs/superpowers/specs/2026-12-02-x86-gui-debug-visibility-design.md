# x86 desktop GUI debug visibility, feedback, and layout

Date: 2026-12-02

## Context

The x86 desktop GUI is the main way to observe the actively developed x86
simulator (Samsung R510 profile, UEFI/jxcore boot). The current window makes it
hard to answer three basic debugging questions:

- What are the general registers and flags right now?
- Where is execution, and which instruction is about to run?
- What just happened, or why did an action fail?

The CODE hex panel has no program-counter marker, the assembler does not follow
a PC jump outside its decoded window, and the status of an operation is only
visible by scrolling the Messages area. Two existing panels (`JRegister` and
`JInfo`) are constructed and added to the `panels` list but never placed in the
window.

The x86 wrapper also loses state the GUI depends on:

- `jCPU.x86.CPU` never overrides `pc()`, so the shared default returns `0` and
  the assembler decodes from address `0` regardless of the real PC.
- `pc(int)` is not overridden, so a PC assignment made through the shared
  interface is discarded.
- `reset()` is not overridden, so Reset does not reset the x86 core.

## Goals

- Show live x86 general registers, RIP/EIP, and RFLAGS/EFLAGS in the desktop
  GUI.
- Highlight the bytes of the current instruction in the CODE hex panel.
- Keep the assembler pane on the live instruction, including after a PC jump.
- Provide feedback through a persistent status bar that shows CPU, mode, PC,
  running/paused state, and the last event or error.
- Dock the x86 register display above the code/assembler area.
- Make unsupported controls explicit instead of silently doing nothing.

## Non-goals

- Editable registers or RIP while paused.
- Stack, memory peek, segment, control, or debug-register views.
- Trace history or a richer breakpoint model.
- Continuous assembler refresh while the CPU is running.
- Layout or behaviour changes for the 8051, RISC-V, ARM, JVM, JS, or NASM GUIs.
- Changes to x86 emulation semantics.

## Design

### 1. x86 CPU state is observable through `iCPU`

In `Simulator/src/jCPU/x86/CPU.java`:

- Override `pc()` to return `core.getPC()`.
- Override `pc(int)` to call `core.setPC(int)`.
- Override `reset()` to call `core.reset()`.
- Override `supportsStepOver()` to return `false`.

In `Simulator/src/jCPU/iCPU.java`:

- Add `default boolean supportsStepOver() { return true; }`.

These accessors only expose existing core state; they do not change execution.

### 2. Read-only x86 register panel

New `Simulator/src/j51/swing/JX86Registers.java`, a `J51Panel` with two
`CardLayout` cards:

- 32-bit card: `EAX EBX ECX EDX ESI EDI EBP ESP EIP EFLAGS`, 8 hex digits.
- Long-mode card: `RAX RBX RCX RDX RSI RDI RBP RSP R8–R15 RIP RFLAGS`,
  16 hex digits.

Values are read through the existing `X86Core` getters (`getReg`, `getReg64`,
`getPC`, `getPC64`, `getFlags`, `getRflags64`). The card is selected from
`CPU.isLongMode()`.

New `Simulator/src/j51/swing/JHexLongField.java` provides fixed-width 64-bit
hex formatting on top of `JFixedField`; the 32-bit card continues to use the
existing `JHexField`.

The panel is read-only. It is hidden for non-x86 CPUs, so existing floorspace
and layouts for other architectures are unchanged.

### 3. Layout and status bar

In `Simulator/src/jCPU/GUI.java`:

- Dock the register panel at `BorderLayout.NORTH` of the existing left split,
  above the CODE/assembler split.
- Add a status bar immediately above the Messages area with fields for CPU,
  CPU mode (`Real`, `Protected`, `Long`), PC (`RIP` for x86), run state
  (`Running`, `Paused`), and the last event.
- Feed the last-event field from the existing `messages(String)` path. Messages
  that begin with `CPU Usage` are excluded. `showError` already prefixes
  messages with `[ERROR]`; the status bar renders those in red.
- Show or hide the register panel when a CPU is selected, and update the
  status bar at the same time.

The Messages area remains the full history; the status bar is the persistent
summary.

### 4. Live updates

- A 250 ms Swing `Timer` runs only while emulation is active and stops on
  Stop, Step over completion, or an exception.
- Each tick refreshes the register panel, the status bar, and the CODE
  highlight.
- The assembler pane is refreshed by the existing Step, Stop, Reset, Go
  completion, and boot actions, not by the timer, so the running emulator does
  not cause constant table rebuilds.

### 5. PC tracking and highlighting

In `Simulator/src/j51/swing/JData.java`:

- Add a highlight address/length, applied by `update(boolean)`.
- Add `moveAddress(int)` so a subclass can re-base the visible window and apply
  a highlight in the same refresh.

In `Simulator/src/j51/swing/JCode.java`:

- On update, if the PC is inside the CPU address space, highlight
  `[pc, pc + getLengthAt(pc))`.
- If the PC leaves the visible 16×16 byte window, re-base the window to the
  containing row before highlighting.
- Clear the highlight when the PC is outside the address space.

In `Simulator/src/j51/swing/JAssembly.java`:

- Store breakpoints by address in a `Set<Integer>` instead of by row index, so
  a re-base does not lose or move them.
- When the PC is not present in the decoded rows, rebuild the table from the
  new PC and select the matching row.

Long-mode RIP values above the 32-bit range are outside the current GUI address
model; the CODE view highlights the low 32-bit PC value when it maps to
simulated memory.

### 6. Unsupported Step over

- The toolbar and menu Step over action is disabled when the selected CPU
  reports `supportsStepOver() == false`.
- If invoked anyway, it reports that Step over is not implemented and points to
  Step into instead of starting a background thread that does nothing.

## Error handling

- Register reads use existing core getters and do not allocate or mutate state.
- A PC outside `[0, getCodeSize())` clears the CODE highlight rather than
  producing an invalid row label or throwing.
- `JAssembly` still guards against an empty table before selecting a row.
- `JCode` follows the PC only when the PC is inside the CPU address space, so
  sentinel PCs used by other simulators (for example a negative JS PC) do not
  re-base the view.
- Status-bar errors are plain text; the full exception stays in the Messages
  area and the logger.

## Tests

- `Simulator/test/jCPU/x86/CPUStateTest.java`: `pc()`, `pc(int)`, and `reset()`
  affect the core.
- `Simulator/test/jCPU/x86/StepOverSupportTest.java`: x86 reports no Step over
  support; the `iCPU` default reports support.
- `Simulator/test/j51/swing/JHexLongFieldTest.java`: 8- and 16-digit
  formatting.
- `Simulator/test/j51/swing/JX86RegistersTest.java`: 32-bit layout values, and
  long-mode layout values with `EIP`/`EAX` absent from the active card.
- `Simulator/test/j51/swing/JCodeHighlightTest.java`: highlight follows the
  instruction length and PC, and re-bases when the PC leaves the window.
- `Simulator/test/j51/swing/JAssemblyFollowTest.java`: a PC jump outside the
  decoded window re-bases the table; address-based breakpoints survive.
- Existing Swing and x86 suites continue to run. The known unrelated
  `X86CoreTest.testRegisterConstantsAndAccess` failure remains the baseline.

## Files expected to change

- `Simulator/src/jCPU/GUI.java`
- `Simulator/src/jCPU/iCPU.java`
- `Simulator/src/jCPU/x86/CPU.java`
- `Simulator/src/j51/swing/JData.java`
- `Simulator/src/j51/swing/JCode.java`
- `Simulator/src/j51/swing/JAssembly.java`
- New `Simulator/src/j51/swing/JHexLongField.java`
- New `Simulator/src/j51/swing/JX86Registers.java`
- New tests under `Simulator/test/jCPU/x86/` and `Simulator/test/j51/swing/`

## Risks

- The 250 ms timer reads core state from the EDT while emulation runs on another
  thread. Register and byte reads are simple field reads, and the timer only
  affects presentation, but the values are a snapshot rather than a
  synchronised pause.
- Re-basing the assembler from a high PC decodes up to 1000 rows bounded by
  `getCodeSize()`; the existing decode cap keeps this bounded.
- Long-mode addresses outside simulated memory cannot be displayed in the
  current int-based CODE/assembler views.
- The orphaned 8051 `JRegister`/`JInfo` panels remain unplaced; re-homing them
  is a separate concern.
