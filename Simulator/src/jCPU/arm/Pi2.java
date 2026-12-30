package jCPU.arm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Loads a flat Raspberry Pi 2 {@code kernel.img} into simulated RAM at
 * {@link Pi2MemoryMap#RAM_BASE} (0x00000000) and returns a CPU ready to run it.
 * <p>
 * The {@link CPU} constructor maps only 1 MB of RAM at {@code RAM_BASE};
 * {@link #loadImage(byte[])} replaces it with a lazily allocated region
 * covering the board's whole RAM space (up to the peripheral window).
 */
public final class Pi2 {

	/** Linux ARM 2G/2G split: PAGE_OFFSET (virt = phys + this). */
	public static final int PAGE_OFFSET = 0x80000000;
	/** Alternate 3G/1G PAGE_OFFSET, mapped for kernels built with that split. */
	public static final int PAGE_OFFSET_3G = 0xC0000000;
	/** High-vector page used when SCTLR.V is set. */
	public static final int HIGH_VECTOR_BASE = 0xFFFF0000;
	public static final int HIGH_VECTOR_SIZE = 0x10000;

	private Pi2() {}

	/**
	 * Maps {@code image} bytes into RAM at {@link Pi2MemoryMap#RAM_BASE}.
	 *
	 * @return a CPU with the image loaded at address 0 (not yet reset)
	 */
	public static CPU loadImage(byte[] image) {
		if (Pi2DiskImage.isDiskImage(image)) {
			try {
				return loadKernel(Pi2DiskImage.readKernel7Image(image));
			} catch (IOException ex) {
				throw new IllegalArgumentException(ex.getMessage(), ex);
			}
		}
		return loadKernel(image);
	}

	private static CPU loadKernel(byte[] image) {
		CPU cpu = new CPU();
		SparseRamRegion mem = cpu.getMemorySpace();

		/* A real Pi 2 has 1 GiB of RAM (0x0–0x3FFFFFFF). Map it lazily so
		 * both large kernel images and runtime writes far beyond the image
		 * are handled. The 3G alias (0xC0000000) must cover kernel virtual
		 * addresses up to ~0xFF000000, so the region needs the full 1 GiB. */
		//mem.unmapRegion(Pi2MemoryMap.RAM_BASE, findRam(mem));
		//mem.mapRegion(Pi2MemoryMap.RAM_BASE, ram);
		/* Linux is linked with a 2G/2G split (PAGE_OFFSET 0x80000000): its
		 * virtual addresses map 1:1 onto physical RAM (virt = phys + PAGE_OFFSET).
		 * jCPU has no MMU, so alias the same backing region there to let the
		 * kernel execute after it switches to virtual addresses. Also cover the
		 * 3G/1G PAGE_OFFSET for kernels built with that configuration. */
		//mem.mapRegion(PAGE_OFFSET, ram);
		//mem.mapRegion(PAGE_OFFSET_3G, ram);
		/* With SCTLR.V set, exceptions vector through 0xFFFF0000. That page
		 * must be backed or the abort handler cannot be reached. */
		//mem.mapRegion(HIGH_VECTOR_BASE, new ByteArrayRegion(HIGH_VECTOR_SIZE));
		mem.load(image);
                
		/* A Pi 2 kernel needs r0/r1/r2 boot parameters — in particular a DTB
		 * in r2 — or it fails before console initialisation. */
		//Pi2BootParams.install(cpu);

		//wireTimer(cpu);
		return cpu;
	}

	/**
	 * Loads a raw Raspberry Pi SD card disk image (MBR/GPT or unpartitioned
	 * FAT), extracts {@code kernel7.img} from the FAT boot partition and maps
	 * it into RAM at {@link Pi2MemoryMap#RAM_BASE}. The disk image is also
	 * attached as the board's SD card through {@link EmmcController}.
	 *
	 * @param diskImagePath path to the raw disk image file
	 * @return a CPU with kernel7.img loaded and the SD controller registered
	 *         (not yet reset)
	 * @throws IOException if the image cannot be read or contains no kernel7.img
	 */
	public static CPU loadDiskImage(String diskImagePath) throws IOException {
		byte[] kernel = Pi2DiskImage.readKernel7Image(diskImagePath);
		CPU cpu = loadKernel(kernel);
		attachSd(cpu, diskImagePath);
		return cpu;
	}

	/**
	 * Loads {@code kernel7.img} from in-memory raw disk image bytes into RAM at
	 * {@link Pi2MemoryMap#RAM_BASE}.
	 */
	public static CPU loadDiskImage(byte[] diskImage) throws IOException {
		return loadKernel(Pi2DiskImage.readKernel7Image(diskImage));
	}

    /**
     * Loads {@code kernel7.img} from a disk image into an existing CPU,
     * leaving its CPU state (PC, registers) to the caller. Used by the GUI.
     *
     * @param cpu
     * @param diskImagePath
     * @return number of kernel bytes copied into RAM
     * @throws java.io.IOException
     */
    public static int loadDiskImageInto(CPU cpu, String diskImagePath) throws IOException {
        byte[] kernel = Pi2DiskImage.readKernel7Image(diskImagePath);
        cpu.getMemorySpace().load(kernel);
        attachSd(cpu, diskImagePath);
        return kernel.length;
    }

	/** Loads {@code kernel7.img} from raw disk image bytes into an existing CPU. */
	public static int loadDiskImageInto(CPU cpu, byte[] diskImage) throws IOException {
		byte[] kernel = Pi2DiskImage.readKernel7Image(diskImage);
		cpu.getMemorySpace().load(kernel);
		return kernel.length;
	}

	/**
	 * Loads either a flat kernel image or a disk image (extracting
	 * {@code kernel7.img} when the bytes are a disk image).
	 */
	public static CPU loadImageOrDisk(byte[] data) throws IOException {
		if (Pi2DiskImage.isDiskImage(data)) {
			return loadDiskImage(data);
		}
		return loadKernel(data);
	}

	/**
	 * Loads {@code image} and wires an {@link EmmcController} backed by
	 * {@code sdPath} over the EMMC register range at
	 * {@link Pi2MemoryMap#EMMC_BASE}. The system timer is also wired at
	 * {@link Pi2MemoryMap#SYSTEM_TIMER_BASE}.
	 *
	 * @return a CPU with the image loaded and the EMMC controller registered
	 *         (not yet reset)
	 */
	public static CPU loadImageWithSd(byte[] image, String sdPath) throws IOException {
		CPU cpu = loadImage(image);
		attachSd(cpu, sdPath);
		return cpu;
	}

	private static void attachSd(CPU cpu, String sdPath) throws IOException {
		SdCard card = new SdCard(sdPath);
		EmmcController ctl = new EmmcController(card, cpu);
		cpu.getVirtualMemorySpace().registerPeripheral(Pi2MemoryMap.EMMC_BASE, 0x1000, ctl);
	}

	public static void wireTimer(CPU cpu) {
		SystemTimer timer = new SystemTimer(cpu);
		cpu.setSystemTimer(timer);
		cpu.getVirtualMemorySpace().registerPeripheral(Pi2MemoryMap.SYSTEM_TIMER_BASE, 0x1000, timer);
	}

	public static MemoryRegion findRam(PhysicalMemorySpace mem) {
		for (PhysicalMemorySpace.MappedRegion mr : mem.getMappedRegions()) {
			if (mr.getBase() == Pi2MemoryMap.RAM_BASE) {
				return mr.getRegion();
			}
		}
		throw new IllegalStateException("no RAM region mapped at " + Integer.toHexString(Pi2MemoryMap.RAM_BASE));
	}

	public static void main(String[] args) throws Exception {
		if (args.length < 1) {
			System.err.println("Usage: Pi2 <kernel7.img|disk.img> [sd.img]");
			System.exit(1);
		}
		CPU cpu;
		try (Pi2DiskImage disk = new Pi2DiskImage(args[0])) {
			if (disk.isDiskImage()) {
				byte[] kernel = disk.readKernel7Image();
				if (args.length >= 2) {
					cpu = loadImageWithSd(kernel, args[1]);
				} else {
					cpu = loadKernel(kernel);
					attachSd(cpu, args[0]);
				}
			} else {
				byte[] image = readImage(args[0]);
				cpu = args.length >= 2 ? loadImageWithSd(image, args[1]) : loadKernel(image);
			}
		}
		cpu.reset();
		cpu.go(0);
	}

	private static byte[] readImage(String path) {
		try {
			byte[] image = Files.readAllBytes(Paths.get(path));
			/* Diagnose the kernel image header: first instruction, magic and
			 * declared load/end offsets. Helps confirm a valid ARM image. */
			StringBuilder sb = new StringBuilder();
			sb.append("[JCPU-IMAGE] path=").append(path).append(" size=0x")
				.append(Integer.toHexString(image.length)).append(" words:");
			for(int i = 0; i < Math.min(16, image.length / 4); i++) {
				int o = i * 4;
				int w = (image[o] & 0xFF) | ((image[o+1] & 0xFF) << 8)
					| ((image[o+2] & 0xFF) << 16) | ((image[o+3] & 0xFF) << 24);
				sb.append(String.format(" 0x%08X", w));
			}
			System.err.println(sb);
			return image;
		} catch (IOException e) {
			System.err.println("Failed to read kernel image: " + e.getMessage());
			System.exit(1);
			return null; /* unreachable; satisfies definite assignment */
		}
	}
}
