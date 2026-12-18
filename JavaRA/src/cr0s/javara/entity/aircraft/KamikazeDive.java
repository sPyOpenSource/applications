package cr0s.javara.entity.aircraft;

import cr0s.javara.combat.Combat;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.weapon.WeaponKamikaze;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.order.Target;
import cr0s.javara.resources.SoundManager;
import cr0s.javara.util.Pos;

/**
 * Suicide attack: the drone speeds up, flies straight into its target and
 * blows up on it, destroying itself. Once started it can't be called off:
 * new orders are ignored, and if the target is destroyed first the drone
 * crashes where the target was. Either way the drone is lost.
 */
public class KamikazeDive extends Activity {
    /** Dive speed compared with cruise speed. */
    public static final double SPEED_BOOST = 1.6;
    /** Within this many pixels of the target's centre the drone hits it. */
    public static final double HIT_DISTANCE = 14;
    /** Over the last few cells the drone homes in directly instead of turning. */
    private static final double HOMING_DISTANCE = 3 * 24;
    /** Give up and blow up wherever it is after this long (about 10 s). */
    private static final int MAX_TICKS = 600;

    private static final WeaponKamikaze BLAST = new WeaponKamikaze();

    private final EntityAircraft aircraft;
    private final Target target;
    /** Where the target was last seen; the drone crashes here if it is gone. */
    private Pos aimPoint;
    private int ticks;
    private boolean detonated;

    public KamikazeDive(EntityAircraft aircraft, Target target) {
	this.aircraft = aircraft;
	this.target = target;
    }

    public Target getTarget() {
	return this.target;
    }

    @Override
    public Activity tick(EntityActor a) {
	if (this.detonated || this.aircraft.isDead()) {
	    return null;
	}
	// Committed: cancelling (a new order) does not stop the dive.
	if (!this.aircraft.airborne) {
	    return Takeoff.before(this.aircraft, this);
	}
	if (this.target.isValidFor(this.aircraft)) {
	    this.aimPoint = this.target.centerPosition();
	}
	if (this.aimPoint == null) {
	    this.aimPoint = this.aircraft.getPosition();
	}

	Pos tc = this.aimPoint;
	Pos c = this.aircraft.getPosition();
	double speed = this.aircraft.getFlySpeed() * SPEED_BOOST;
	double left = Math.hypot(tc.getX() - c.getX(), tc.getY() - c.getY());
	if (left <= HOMING_DISTANCE) {
	    // Close in: point straight at it, so the turning circle can't make it miss.
	    this.aircraft.setHeading(Math.atan2(tc.getY() - c.getY(), tc.getX() - c.getX()));
	    this.aircraft.advance(Math.min(speed, left));
	    // Dropping towards the ground: the picture shrinks a little.
	    this.aircraft.setAltitudeScale(0.7 + 0.3 * left / HOMING_DISTANCE);
	} else {
	    this.aircraft.steerTowards(tc.getX(), tc.getY(), speed);
	}
	c = this.aircraft.getPosition();
	left = Math.hypot(tc.getX() - c.getX(), tc.getY() - c.getY());

	if (left <= HIT_DISTANCE || ++this.ticks > MAX_TICKS) {
	    detonate(left <= HIT_DISTANCE ? tc : c);
	    return null;
	}
	return this;
    }

    private void detonate(Pos at) {
	this.detonated = true;
	Combat.doImpacts(at, BLAST, this.aircraft, 1f);
	Warhead wh = BLAST.warheads.get(0);
	if (this.aircraft.owner != null && this.aircraft.owner.world != null) {
	    this.aircraft.owner.world.spawnExplosionAt(at, wh.explosion);
	}
	SoundManager.getInstance().playSfxAt(wh.impactSound, at);
	this.aircraft.setDead();
	// Gone at once, not at the next clean-up of dead units.
	if (this.aircraft.owner != null) {
	    this.aircraft.owner.entities.remove(this.aircraft);
	}
    }
}
