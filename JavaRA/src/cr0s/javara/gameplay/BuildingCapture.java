package cr0s.javara.gameplay;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.building.common.EntityConcreteWall;
import cr0s.javara.entity.building.common.EntityWall;

/** An engineer going into an enemy building and taking it over. */
public final class BuildingCapture {
    private BuildingCapture() {
    }

    /** Whether this engineer could take this building: an enemy's, alive, and not a wall. */
    public static boolean canCapture(EntityActor engineer, EntityBuilding b) {
	if (engineer == null || b == null || engineer.isDead() || b.isDead()
		|| engineer.owner == null || b.owner == null || engineer.owner == b.owner) {
	    return false;
	}
	if (b instanceof EntityWall || b instanceof EntityConcreteWall) {
	    return false;
	}
	return b.owner.isEnemyFor(engineer.owner);
    }

    /**
     * The building switches to the engineer's side and the engineer is used up.
     * Returns false (and changes nothing) if it can't be captured.
     */
    public static boolean capture(EntityActor engineer, EntityBuilding b) {
	if (!canCapture(engineer, b)) {
	    return false;
	}
	Player from = b.owner;
	Player to = engineer.owner;

	from.getBase().removeBuilding(b);
	from.entities.remove(b);

	b.owner = to;
	b.cancelActivity();
	if (!to.entities.contains(b)) {
	    to.entities.add(b);
	}
	to.getBase().addBuilding(b);

	// The engineer went inside.
	engineer.setDead();
	to.entities.remove(engineer);
	return true;
    }
}
