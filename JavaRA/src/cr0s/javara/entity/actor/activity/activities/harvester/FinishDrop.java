package cr0s.javara.entity.actor.activity.activities.harvester;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.vehicle.common.EntityHarvester;

public class FinishDrop extends Activity {

    // Time for the unloading animation to play back down (see EntityHarvester).
    private static final int FINISH_DELAY_TICKS = EntityHarvester.DROPPING_FRAMES * EntityHarvester.DROPPING_FRAMES_DELAY_TICKS;
    private int waitTicks = FINISH_DELAY_TICKS;
    
    @Override
    public Activity tick(EntityActor a) {
	
	if (--this.waitTicks <= 0) {
            a.owner.base.gainCash(200);
	    return nextActivity;
	}
	
	return this;
    }

}
