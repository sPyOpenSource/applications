package cr0s.javara.entity.infantry;

import cr0s.javara.combat.Armament;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.AttackFrontal;
import cr0s.javara.combat.attack.AutoTarget;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.combat.weapon.WeaponDogBite;

import cr0s.javara.entity.IHaveCost;
import cr0s.javara.entity.ISelectable;
import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.render.Sequence;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.Pos;

/**
 * Dog - fast attack infantry unit that excels at hunting down enemy infantry.
 * Low health but very quick, cheap to train.
 */
public class EntityDog extends EntityInfantry implements ISelectable, IHaveCost, ICanAttack {

    private final int BUILD_COST = 50;

    public EntityDog(Pos pos) {
	this(pos, SubCell.CENTER);
    }

    public EntityDog(Pos pos,
	    SubCell sub) {
	super(pos, sub);

	this.texture = ResourceManager.getInstance().getConquerTexture("dog.shp");

	this.setMaxHp(30);
	this.setHp(30);

	this.currentFrame = 0;

	// dog.shp has its own layout (it is not the soldiers' e1.shp):
	//   0-7 standing, one per facing; 8-55 running, 6 frames x 8 facings;
	//   56-103 leaping attack, 6 x 8; 104-215 eight deaths of 14 frames;
	//   216-223 lying down, 224-234 sitting; 235-250 blown up; 251-264 burning.
	this.standSequence = new Sequence(texture, 0, 8, 0, 0, null);
	this.runSequence = new Sequence(texture, 8, 8, 6, 1, null);
	this.runSequence.setIsLoop(true);
	this.attackingSequence = new Sequence(texture, 56, 8, 6, 1, null);
	this.idleSequences.add(new Sequence(texture, 216, 0, 8, 2, null));
	this.idleSequences.add(new Sequence(texture, 224, 0, 11, 2, null));
	// Indexed by the warhead's infDeath: 1-2 shot, 3 small blast,
	// 4 explosion, 5 fire, 6 Tesla shock.
	this.deathSequences.add(new Sequence(texture, 104, 0, 14, 2, null));
	this.deathSequences.add(new Sequence(texture, 118, 0, 14, 2, null));
	this.deathSequences.add(new Sequence(texture, 132, 0, 14, 2, null));
	this.deathSequences.add(new Sequence(texture, 235, 0, 16, 2, null));
	this.deathSequences.add(new Sequence(texture, 251, 0, 14, 2, null));
	this.deathSequences.add(new Sequence(electro, 0, 14, 0, 1, null));

	this.attack = new AttackFrontal(this);
	Armament arma = new Armament(this, new WeaponDogBite());
	arma.addBarrel(new Pos(0, 0), 0);
	this.attack.addArmament(arma);

	this.ordersList.addAll(this.attack.getOrders());
	this.autoTarget = new AutoTarget(this, this.attack);

	this.setName("dog");
    }

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);
    }

    @Override
    public int getMinimumEnoughRange() {
	return 2;
    }

    @Override
    public int getWaitAverageTime() {
	return 30;
    }

    @Override
    public int getWaitSpreadTime() {
	return 10;
    }

    @Override
    public int getRevealingRange() {
	return 5;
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
    
    @Override
    public float getMoveSpeed() {
	return 1.4f; // 6 ticks per cell; soldiers take 10
    }

    /** A dog's gallop steps every other tick, so the legs keep up with the ground. */
    @Override
    protected int getAnimationTicksPerStep() {
	return 2;
    }
}
