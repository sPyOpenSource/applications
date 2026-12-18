package cr0s.javara.entity.aircraft;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.building.EntityBuilding;

/**
 * Land on an air field: fly to a point short of the runway, line up with it,
 * descend along the centre line (the sprite shrinks) and roll to a stop.
 * A new order before touchdown aborts the landing and the aircraft climbs
 * away; once down it stays parked until the next order, which starts with a
 * takeoff.
 */
public class Land extends Activity {
    private enum Phase { APPROACH, FINAL, ROLLOUT }

    private final EntityAircraft aircraft;
    private final EntityBuilding airField;
    private Phase phase = Phase.APPROACH;
    private double speed;
    private int ticks;

    public Land(EntityAircraft aircraft, EntityBuilding airField) {
	this.aircraft = aircraft;
	this.airField = airField;
    }

    @Override
    public Activity tick(EntityActor a) {
	if (this.airField == null || this.airField.isDead()) {
	    return this.nextActivity;
	}
	if (this.isCancelled && this.phase != Phase.ROLLOUT) {
	    if (this.aircraft.altitudeScale < 1.0) {
		Takeoff climb = new Takeoff(this.aircraft, null);
		climb.nextActivity = this.nextActivity;
		this.aircraft.setAirborne(false);
		return climb;
	    }
	    return this.nextActivity;
	}

	double[] r = EntityAircraft.runway(this.airField);
	double cruise = this.aircraft.getFlySpeed();
	double radius = this.aircraft.getTurnRadius();
	double finalLength = Math.max(3 * 24, radius * 2.5);

	switch (this.phase) {
	case APPROACH: {
	    // A point on the extended centre line, far enough out to line up.
	    double ax = r[0] - finalLength;
	    double left = this.aircraft.steerTowards(ax, r[2], cruise);
	    if (left < Math.max(10, radius * 0.6) || ++this.ticks > 900) {
		this.phase = Phase.FINAL;
		this.ticks = 0;
	    }
	    return this;
	}
	case FINAL: {
	    // Aim a little ahead along the centre line so the turn eases onto it.
	    double px = Math.max(this.aircraft.getPosition().getX() + radius, r[0]);
	    this.aircraft.steerTowards(px, r[2], cruise * 0.8);
	    double x = this.aircraft.getPosition().getX();
	    double dy = Math.abs(this.aircraft.getPosition().getY() - r[2]);
	    double from = r[0] - finalLength;
	    double t = Math.max(0, Math.min(1, (x - from) / (r[0] - from)));
	    this.aircraft.setAltitudeScale(1.0 - (1.0 - EntityAircraft.GROUND_SCALE) * t);
	    if (x >= r[0]) {
		if (dy > 10 || Math.abs(this.aircraft.angleTo(x + 100, r[2])) > Math.toRadians(20)) {
		    // Not lined up: go around and try again.
		    this.aircraft.setAltitudeScale(1.0);
		    this.phase = Phase.APPROACH;
		    return this;
		}
		this.aircraft.setCenter(x, r[2]);
		this.aircraft.setHeading(0);
		this.aircraft.setAirborne(false);
		this.aircraft.setAltitudeScale(EntityAircraft.GROUND_SCALE);
		this.speed = cruise * 0.8;
		this.phase = Phase.ROLLOUT;
	    }
	    return this;
	}
	case ROLLOUT:
	default: {
	    // Brake to a stop before the end of the runway.
	    double x = this.aircraft.getPosition().getX();
	    double room = Math.max(1, r[1] - 8 - x);
	    this.speed = Math.max(0, Math.min(this.speed, Math.sqrt(room) * 0.35));
	    if (this.speed < 0.15 || x >= r[1] - 8) {
		return this.nextActivity;
	    }
	    this.aircraft.advance(this.speed);
	    return this;
	}
	}
    }
}
