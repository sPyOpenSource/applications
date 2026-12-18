package cr0s.javara.entity.aircraft;

import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/** Attack for aircraft: fires at targets within a forward arc and attacks in strafing runs. */
public class AttackAircraft extends AttackBase {
    private final EntityAircraft aircraft;
    private final double fireArcRadians;

    public AttackAircraft(EntityAircraft aircraft, double fireArcDegrees) {
	super(aircraft);
	this.aircraft = aircraft;
	this.fireArcRadians = Math.toRadians(fireArcDegrees);
    }

    @Override
    protected boolean canAttack(Target tgt) {
	if (!super.canAttack(tgt)) {
	    return false;
	}
	Pos tc = tgt.centerPosition();
	return tc != null && Math.abs(this.aircraft.angleTo(tc.getX(), tc.getY())) <= this.fireArcRadians;
    }

    @Override
    public Activity getAttackActivity(Target tgt, boolean allowMove) {
	if (this.chooseArmamentForTarget(tgt) == null) {
	    return null;
	}
	if (this.aircraft instanceof EntityDrone d && d.wantsToDiveAt(tgt)) {
	    return d.beginDive(tgt);
	}
	return new AttackRun(this.aircraft, this, tgt);
    }
}
