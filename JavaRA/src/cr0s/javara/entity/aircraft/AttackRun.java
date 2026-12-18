package cr0s.javara.entity.aircraft;

import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/**
 * Strafing attack: fly at the target firing while it is ahead, pass over it,
 * carry on a little, then turn and come back for another run. Aircraft never
 * stop and pivot in place.
 */
public class AttackRun extends Activity {
    private final EntityAircraft aircraft;
    private final AttackBase attack;
    private final Target target;
    private int overshootTicks;

    public AttackRun(EntityAircraft aircraft, AttackBase attack, Target target) {
	this.aircraft = aircraft;
	this.attack = attack;
	this.target = target;
    }

    public Target getTarget() {
	return this.target;
    }

    @Override
    public Activity tick(EntityActor a) {
	if (this.isCancelled || !this.target.isValidFor(this.aircraft)) {
	    this.attack.isAttacking = false;
	    return this.nextActivity;
	}
	if (!this.aircraft.airborne) {
	    return Takeoff.before(this.aircraft, this);
	}

	Pos tc = this.target.centerPosition();
	double speed = this.aircraft.getFlySpeed();
	if (this.overshootTicks > 0) {
	    this.overshootTicks--;
	    this.aircraft.advance(speed);
	} else {
	    double left = this.aircraft.steerTowards(tc.getX(), tc.getY(), speed);
	    // Passed over the target (or as close as the turning circle allows):
	    // keep going straight for a couple of cells before turning back.
	    if (left < Math.max(30.0, this.aircraft.getTurnRadius() * 1.5)) {
		this.overshootTicks = (int) (2.5 * 24 / speed);
	    }
	}

	this.attack.doAttack(this.target);
	this.attack.isAttacking = true;
	return this;
    }
}
