package AI;

import jx.sound.PCMDevice;
import jx.sound.SoundMixer;
import jx.timer.TimerManager;
import jx.zero.Debug;
import jx.zero.InitialNaming;

import org.jnode.driver.sound.IntelSoundDevices;

/**
 * The sound service, as the portal "Sound" of the naming service.
 *
 * This class is not in the library of the mixer, because the kernel refuses a service whose class
 * is loaded in the domain that gets the portal: the naming service has loaded all of jdk0.jll.
 */
final class SoundService extends SoundMixer {

    private SoundService(PCMDevice device, TimerManager timerManager) {
        super(device, timerManager);
    }

    /** Start everything in a thread, so the boot does not wait for the hardware. */
    static void start(final IntelSoundDevices devices, final TimerManager timerManager) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final PCMDevice device = devices.init();
                    if (device == null) {
                        return;
                    }
                    final SoundService service = new SoundService(device, timerManager);
                    service.start();
                    InitialNaming.getInitialNaming().registerPortal(service, PORTAL_NAME);
                    Debug.out.println("Sound: portal '" + PORTAL_NAME + "' registered for "
                        + device.getName());
                } catch (Throwable t) {
                    Debug.out.println("Sound: " + t);
                }
            }
        }, "Sound").start();
    }
}
