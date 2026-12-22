package AI;

import jx.timer.AlarmClock;
import jx.timer.TimerManager;
import jx.zero.CPUManager;
import jx.zero.InitialNaming;
import jx.zero.Naming;
import jx.zero.Service;

/**
 * The portal "AlarmClock". The timer manager itself is only known in this domain: the kernel
 * refuses it as a service, because its class is loaded in the domain of the naming service.
 */
final class AlarmClockService implements AlarmClock, Service {

    private static final int SHORTEST_MILLIS = 1000;

    private final TimerManager timerManager;
    private final CPUManager cpuManager;

    private AlarmClockService(TimerManager timerManager, CPUManager cpuManager) {
        this.timerManager = timerManager;
        this.cpuManager = cpuManager;
    }

    static void start(TimerManager timerManager) {
        final Naming naming = InitialNaming.getInitialNaming();
        final CPUManager cpuManager = (CPUManager) naming.lookup("CPUManager");
        naming.registerPortal(new AlarmClockService(timerManager, cpuManager), PORTAL_NAME);
        naming.registerPortal(new AlarmClockService(timerManager, cpuManager), CERTBOT_NAME);
    }

    @Override
    public void sleep(int millis) {
        // Not shorter: the timer must not expire before the thread blocks
        timerManager.unblockInMillis(cpuManager.getCPUState(),
            millis < SHORTEST_MILLIS ? SHORTEST_MILLIS : millis);
        cpuManager.block();
    }
}
