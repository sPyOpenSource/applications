package cr0s.javara.entity.aircraft;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.util.Pos;

/**
 * Fly to a point along a smooth curve: the aircraft keeps moving forward and
 * turns no faster than its turn rate, instead of stepping cell by cell and
 * snapping its heading.
 */
public class Fly extends Activity {
    private final EntityAircraft aircraft;
    private final double destX, destY;
    private final double arriveRadius;
    private final int maxTicks;
    private int ticks;

    /**
     * @param dest         pixel position to fly to
     * @param arriveRadius stop this close to dest, in pixels
     */
    public Fly(EntityAircraft aircraft, Pos dest, double arriveRadius) {
	this.aircraft = aircraft;
	this.destX = dest.getX();
	this.destY = dest.getY();
	// A point inside the turning circle can only be orbited, never reached.
	this.arriveRadius = Math.max(Math.max(arriveRadius, 8.0), aircraft.getTurnRadius() * 1.2);
	Pos c = aircraft.getPosition();
	double dist = Math.hypot(this.destX - c.getX(), this.destY - c.getY());
	this.maxTicks = (int) (dist / aircraft.getFlySpeed() * 3) + 200;
    }

    @Override
    public Activity tick(EntityActor a) {
	if (this.isCancelled) {
	    return this.nextActivity;
	}
	if (!this.aircraft.airborne) {
	    return Takeoff.before(this.aircraft, this);
	}
	double left = this.aircraft.steerTowards(this.destX, this.destY, this.aircraft.getFlySpeed());
	if (left <= this.arriveRadius || ++this.ticks > this.maxTicks) {
	    return this.nextActivity;
	}
	return this;
    }
}
