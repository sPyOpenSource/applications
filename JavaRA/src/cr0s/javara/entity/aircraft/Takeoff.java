package cr0s.javara.entity.aircraft;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.building.EntityBuilding;

/**
 * Takeoff: roll down the air field runway speeding up, lift off past its end
 * and climb (the sprite grows to full size). Without a runway under it the
 * aircraft just climbs straight ahead. Orders that arrive meanwhile run once
 * it is airborne; the roll itself is not cut short.
 */
public class Takeoff extends Activity {
    private static final int CLIMB_TICKS = 40;

    private final EntityAircraft aircraft;
    private final EntityBuilding airField;
    private boolean started;
    private boolean rolling;
    private double speed;
    private int climbTick;

    public Takeoff(EntityAircraft aircraft, EntityBuilding airField) {
	this.aircraft = aircraft;
	this.airField = airField;
    }

    /** A takeoff that hands over to {@code then} once airborne. */
    static Activity before(EntityAircraft aircraft, Activity then) {
	EntityBuilding af = (aircraft instanceof EntityDrone d) ? d.getHomeBase() : null;
	Takeoff t = new Takeoff(aircraft, af);
	t.nextActivity = then;
	return t;
    }

    @Override
    public Activity tick(EntityActor a) {
	if (!this.started) {
	    this.started = true;
	    this.speed = this.aircraft.getFlySpeed() * 0.15;
	    this.rolling = false;
	    if (this.airField != null && !this.airField.isDead()) {
		double[] r = EntityAircraft.runway(this.airField);
		double cx = this.aircraft.getPosition().getX();
		double cy = this.aircraft.getPosition().getY();
		// Only roll if we are actually on this runway.
		if (Math.abs(cy - r[2]) < 12 && cx >= r[0] - 12 && cx < r[1]) {
		    this.rolling = true;
		    this.aircraft.setHeading(0);
		}
	    }
	    if (!this.rolling) {
		this.speed = this.aircraft.getFlySpeed() * 0.5;
	    }
	}

	double cruise = this.aircraft.getFlySpeed();
	if (this.rolling) {
	    double[] r = EntityAircraft.runway(this.airField);
	    this.speed = Math.min(cruise, this.speed + cruise * 0.03);
	    this.aircraft.advance(this.speed);
	    if (this.aircraft.getPosition().getX() >= r[1] || this.airField.isDead()) {
		this.rolling = false;
	    }
	    return this;
	}

	// Climb: keep accelerating straight ahead while the sprite grows.
	this.climbTick++;
	this.speed = Math.min(cruise, this.speed + cruise * 0.05);
	this.aircraft.advance(this.speed);
	double t = Math.min(1.0, this.climbTick / (double) CLIMB_TICKS);
	this.aircraft.setAltitudeScale(EntityAircraft.GROUND_SCALE + (1.0 - EntityAircraft.GROUND_SCALE) * t);
	if (t >= 1.0) {
	    this.aircraft.setAirborne(true);
	    return this.nextActivity;
	}
	return this;
    }
}
