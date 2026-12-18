package cr0s.javara.entity.actor.activity.activities.harvester;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.actor.activity.activities.Turn;
import cr0s.javara.entity.building.common.EntityProc;
import cr0s.javara.entity.vehicle.common.EntityHarvester;

public class DropResources extends Activity {

    private static final int WAITING_TICKS_PER_RESOURCE = 1;
    private int waitingTicks;
    
    public DropResources(EntityHarvester harv) {
	// Long enough for the unloading animation to tip the bin all the way up.
	this.waitingTicks = Math.max(DropResources.WAITING_TICKS_PER_RESOURCE * harv.getCapacity(),
		EntityHarvester.DROPPING_FRAMES * EntityHarvester.DROPPING_FRAMES_DELAY_TICKS + 10);
    }
    
    @Override
    public Activity tick(EntityActor a) {
	if (isCancelled) {
	    return nextActivity;
	}
	
	EntityHarvester harv = (EntityHarvester) a;
	
	// Our target refiner is dead
	if (harv.linkedProc == null || harv.linkedProc.isDead() || harv.linkedProc.isDestroyed()) {
	    queueActivity(new DeliverResources()); // try to find another one refinery
	    return nextActivity;
	}	
	
	// If we're trying to drop resources not inside the refiner
	if (harv.getPos() == harv.linkedProc.getHarvesterCell()) {
	    // Try to advance to refiner
	    DeliverResources deliverActivity = new DeliverResources();
	    deliverActivity.queueActivity(this.nextActivity);
	    queueActivity(deliverActivity);
	    
	    return nextActivity;
	}
	
	// If we not on drop facing, turn to it
	if (harv.currentFacing != EntityProc.HARV_FACING) {
	    Turn turnActivity = new Turn(harv, EntityProc.HARV_FACING, 1);
	    turnActivity.queueActivity(this);
	    
	    return turnActivity;
	}
	
	if (--this.waitingTicks <= 0) {
	    actuallyDropResources(harv);
	    
	    queueActivity(new FinishDrop());
	    queueActivity(new FindResources());
	    return nextActivity;
	}
	
	return this;
    }

    private void actuallyDropResources(EntityHarvester harv) {
	harv.clearContents();
    }
}
