package cr0s.javara.combat.weapon;

import cr0s.javara.combat.ArmorType;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.TargetType;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.Weapon;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/**
 * The blast of a drone flying itself into its target. Not mounted as a gun:
 * the drone's dive sets it off where it hits.
 */
public class WeaponKamikaze extends Weapon {
    /** Kills a heavy tank (550 HP) or wrecks a small building in one hit. */
    public static final int DAMAGE = 600;

    public WeaponKamikaze() {
	super(1, 1f);
	Warhead wh = new Warhead();
	wh.damage = DAMAGE;
	wh.spread = 1.5f;
	wh.explosion = "art-exp1.shp";
	wh.impactSound = "kaboom12";
	wh.waterExplosion = "";
	wh.waterImpactSound = "";
	this.firingSound = "";
	wh.leavesSmudge = true;
	wh.isCraterSmudge = true;
	wh.effectiveness.put(ArmorType.NONE, 100);
	wh.effectiveness.put(ArmorType.LIGHT, 100);
	wh.effectiveness.put(ArmorType.HEAVY, 90);
	wh.effectiveness.put(ArmorType.WOOD, 100);
	wh.effectiveness.put(ArmorType.CONCRETE, 100);
	this.warheads.add(wh);
	this.validTargets.add(TargetType.GROUND);
	this.validTargets.add(TargetType.WATER);
    }

    @Override
    public Projectile createProjectile(int fcng, Pos muzzlePosition, EntityActor srcActor, Pos centerPosition, Target tgt) {
	return null; // never fired: KamikazeDive detonates it
    }
}
