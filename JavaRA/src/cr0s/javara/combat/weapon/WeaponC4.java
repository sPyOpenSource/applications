package cr0s.javara.combat.weapon;

import cr0s.javara.combat.ArmorType;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.TargetType;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.Weapon;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.effect.C4Charge;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/**
 * Tanya's C4: she walks up to a building and plants a charge that blows it
 * up a couple of seconds later. Only works on buildings.
 */
public class WeaponC4 extends Weapon {
    /** Ticks between charges; longer than the fuse, so one charge at a time. */
    public static final int ROF = 90;
    /**
     * Reach in cells, measured to the building's centre: enough to plant on a
     * 3x3 building from a cell next to it.
     */
    public static final float WEAPON_RANGE = 3f;
    /** Enough to destroy any building. */
    public static final int DAMAGE = 10000;

    public WeaponC4() {
	super(ROF, WEAPON_RANGE);

	Warhead wh = new Warhead();
	wh.damage = DAMAGE;
	wh.spread = 0.1f;
	wh.explosion = "art-exp1.shp";
	wh.impactSound = "kaboom12";
	wh.waterExplosion = "";
	wh.waterImpactSound = "";
	this.firingSound = "";
	wh.leavesSmudge = false;

	// Buildings only (they are CONCRETE or WOOD).
	wh.effectiveness.put(ArmorType.CONCRETE, 100);
	wh.effectiveness.put(ArmorType.WOOD, 100);
	wh.effectiveness.put(ArmorType.NONE, 0);
	wh.effectiveness.put(ArmorType.LIGHT, 0);
	wh.effectiveness.put(ArmorType.HEAVY, 0);

	this.warheads.add(wh);
	this.validTargets.add(TargetType.GROUND);
	this.burst = 1;
	this.burstDelay = 3;
    }

    @Override
    public Projectile createProjectile(int fcng, Pos muzzlePosition,
	    EntityActor srcActor, Pos centerPosition, Target tgt) {
	C4Charge c4 = new C4Charge(srcActor, muzzlePosition, centerPosition, (EntityActor) tgt.getTargetEntity());
	c4.weapon = this;
	return c4;
    }
}
