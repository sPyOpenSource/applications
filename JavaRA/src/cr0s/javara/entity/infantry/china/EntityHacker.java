package cr0s.javara.entity.infantry.china;

import cr0s.javara.combat.Armament;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.AttackFrontal;
import cr0s.javara.combat.attack.AutoTarget;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.combat.weapon.WeaponM1Carabine;

import cr0s.javara.entity.IHaveCost;
import cr0s.javara.entity.ISelectable;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.render.Sequence;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.Pos;

/**
 * Hacker - a support infantry unit that can infiltrate and disable enemy
 * buildings and systems from within. Lightly armed with a pistol, low health,
 * and cheap to train, similar to a Spy but focused on electronic warfare.
 */
public class EntityHacker extends EntityInfantry implements ISelectable, IHaveCost, ICanAttack {

    private final int BUILD_COST = 75;

    /** Ticks a hacker must stand still before it starts hacking (about 3 s). */
    public static final int HACK_SETUP_TICKS = 180;
    /** Ticks between payouts while hacking (about 4 s). */
    public static final int HACK_INTERVAL_TICKS = 240;
    /** Cash each payout adds to the owner. Pays back the hacker in about 30 s. */
    public static final int HACK_CASH = 10;

    private int idleTicks;
    private int hackTicks;
    private int totalHacked;

    public EntityHacker(Pos pos) {
	this(pos, SubCell.CENTER);
    }

    public EntityHacker(Pos pos,
	    SubCell sub) {
	super(pos, sub);

	this.texture = ResourceManager.getInstance().getInfantryTexture("spy.shp");

	this.setMaxHp(25);
	this.setHp(25);

	this.currentFrame = 0;

	this.standSequence = new Sequence(texture, 0, 8, 0, 0, null);
	this.runSequence = new Sequence(texture, 16, 8, 6, 2, null);
	this.runSequence.setIsLoop(true);

	this.attackingSequence = new Sequence(texture, 64, 8, 8, 2, null);

	this.idleSequences.add(new Sequence(texture, 272, 0, 14, 2, null));
	this.idleSequences.add(new Sequence(texture, 287, 0, 16, 2, null));

	this.deathSequences.add(new Sequence(texture, 304, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 312, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 320, 0, 8, 2, null));
	this.deathSequences.add(new Sequence(texture, 328, 0, 12, 2, null));
	this.deathSequences.add(new Sequence(texture, 340, 0, 18, 2, null));
	this.deathSequences.add(new Sequence(electro, 0, 14, 0, 1, null));

	this.attack = new AttackFrontal(this);
	Armament arma = new Armament(this, new WeaponM1Carabine());
	arma.addBarrel(new Pos(0, 0), 0);
	this.attack.addArmament(arma);

	this.ordersList.addAll(this.attack.getOrders());
	this.autoTarget = new AutoTarget(this, this.attack);

	this.setName("hacker");
    }

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);
	this.updateHacking();
    }

    /** Stands still and hacks: earns cash for its owner while idle and alive. */
    private void updateHacking() {
	if (this.isDead() || this.owner == null || this.owner.base == null
		|| this.currentActivity != null || this.attack.isAttacking) {
	    this.idleTicks = 0;
	    this.hackTicks = 0;
	    return;
	}
	if (this.idleTicks < HACK_SETUP_TICKS) {
	    this.idleTicks++;
	    return;
	}
	if (++this.hackTicks >= HACK_INTERVAL_TICKS) {
	    this.hackTicks = 0;
	    this.owner.base.gainCash(HACK_CASH);
	    this.totalHacked += HACK_CASH;
	}
    }

    public boolean isHacking() {
	return this.idleTicks >= HACK_SETUP_TICKS;
    }

    public int getTotalHacked() {
	return this.totalHacked;
    }

    @Override
    public int getMinimumEnoughRange() {
	return 3;
    }

    @Override
    public int getWaitAverageTime() {
	return 50;
    }

    @Override
    public int getWaitSpreadTime() {
	return 10;
    }

    @Override
    public int getRevealingRange() {
	return 4;
    }

    @Override
    public void select() {
	this.isSelected = true;
    }

    @Override
    public void cancelSelect() {
	this.isSelected = false;
    }

    @Override
    public boolean isSelected() {
	return this.isSelected;
    }

    @Override
    public int getBuildingCost() {
	return BUILD_COST;
    }

    @Override
    public AttackBase getAttackStrategy() {
	return this.attack;
    }
}
