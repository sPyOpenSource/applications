package cr0s.javara.combat.weapon;

import cr0s.javara.combat.ArmorType;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.TargetType;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.Weapon;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.gameplay.BuildingCapture;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

/**
 * Not a gun: the engineer walks up to an enemy building and goes inside to
 * take it over. Only "works" on buildings, so the attack order picks it for
 * them; it does no damage.
 */
public class WeaponCapture extends Weapon {
    public static final int ROF = 30;
    /** Reach in cells to the building's centre: enough from a cell next to a 3x3 building. */
    public static final float WEAPON_RANGE = 3f;

    public WeaponCapture() {
	super(ROF, WEAPON_RANGE);

	Warhead wh = new Warhead();
	wh.damage = 0;
	wh.explosion = "";
	wh.impactSound = "";
	wh.waterExplosion = "";
	wh.waterImpactSound = "";
	this.firingSound = "";
	wh.leavesSmudge = false;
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
	if (tgt.getTargetEntity() instanceof EntityBuilding) {
	    BuildingCapture.capture(srcActor, (EntityBuilding) tgt.getTargetEntity());
	}
	// Nothing flies: an empty effect that is gone on its first tick.
	return new Projectile(srcActor, muzzlePosition, centerPosition, null, 1, 1) {
	    @Override
	    public void updateEntity(long delta) {
		this.setDead();
		if (this.owner != null) {
		    this.owner.entities.remove(this);
		}
	    }

	    @Override
	    public javafx.scene.layout.StackPane renderEntity() {
		return null;
	    }
	};
    }
}
