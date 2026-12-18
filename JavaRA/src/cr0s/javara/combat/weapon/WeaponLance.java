package cr0s.javara.combat.weapon;

import cr0s.javara.combat.ArmorType;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.TargetType;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.Weapon;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.effect.Bullet;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/**
 * Knight's lance: a heavy charging thrust at close range. Deadly to
 * infantry, still hurts light vehicles, weak against tanks and buildings.
 */
public class WeaponLance extends Weapon {
    public static final int ROF = 35;
    public static final float WEAPON_RANGE = 1.6f;
    public static final int DAMAGE = 55;
    private static final float PROJECTILE_SPEED = 48f;

    public WeaponLance() {
	super(ROF, WEAPON_RANGE);

	Warhead wh = new Warhead();
	wh.damage = DAMAGE;
	wh.spread = 0.1f;
	wh.explosion = "piffpiff.shp";
	wh.impactSound = "";
	wh.waterExplosion = "wpifpif.shp";
	wh.waterImpactSound = "";
	this.firingSound = "";
	wh.infDeath = 2;
	wh.leavesSmudge = false;

	wh.effectiveness.put(ArmorType.NONE, 100);
	wh.effectiveness.put(ArmorType.WOOD, 35);
	wh.effectiveness.put(ArmorType.LIGHT, 60);
	wh.effectiveness.put(ArmorType.HEAVY, 20);
	wh.effectiveness.put(ArmorType.CONCRETE, 15);
	this.warheads.add(wh);
	this.validTargets.add(TargetType.GROUND);
	this.burst = 1;
	this.burstDelay = 3;
    }

    @Override
    public Projectile createProjectile(int fcng, Pos muzzlePosition,
	    EntityActor srcActor, Pos centerPosition, Target tgt) {
	// Melee: an invisible, very short "projectile" that lands at once.
	return new Bullet(srcActor, muzzlePosition, centerPosition, (EntityActor) tgt.getTargetEntity(), 24, 24, 0, 0, 0, "", this, PROJECTILE_SPEED);
    }
}
