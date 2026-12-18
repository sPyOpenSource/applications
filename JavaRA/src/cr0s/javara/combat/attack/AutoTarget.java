package cr0s.javara.combat.attack;

import java.util.ArrayList;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.gameplay.Player;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;

public class AutoTarget {    
    public int minimumScanInterval = 3;
    public int maximumScanInterval = 8;
    public int scanRadius = -1;

    public boolean targetWhenIdle = true;
    public boolean targetWhenDamaged = true;
    public boolean enableStances = true;
    public boolean allowMovement = true;
    
    public UnitStance initialStance = UnitStance.ATTACK_ANYTHING;
    public UnitStance stance;
    public EntityActor agressor;
    public EntityActor targetedActor;
    public float RANGE_TOLERANCE = 0.5f;
    
    private final AttackBase attack;
    private final EntityActor self;
    private AttackTurreted at;
    private int nextScanTime = 0;
    
    public AutoTarget(EntityActor self, AttackBase attack) {
	this.self = self;
	
	this.attack = attack;
	if (attack instanceof AttackTurreted attackTurreted) {
	    this.at = attackTurreted;
	}
	
	this.stance = this.initialStance;
    }
    
    //public void damaged(AttackInfo e) {
	//
    //}
    
    public void update(long delta) {
	if (this.self.isIdle()) {
	    this.tickIdle();
	} else {
	   this.tick();
	}
    }

    private void tick() {
	if (this.nextScanTime > 0) {
	    --this.nextScanTime;
	}
    }

    private void tickIdle() {
	// We can't attack in current stance, so do nothing
	if (this.stance == UnitStance.DEFEND || !this.targetWhenIdle) {
	    return;
	}
	
	boolean allowMove = this.allowMovement && this.stance != UnitStance.DEFEND;
	if (this.at == null || this.at.target == null || !this.at.isReachableTarget(this.at.target, allowMove)) {
	    this.scanAndAttack();
	}
    }

    private void scanAndAttack() {
	EntityActor targetActor = this.scanForTarget(null);
	
	if (targetActor != null) {
	    this.attack(targetActor);
	}
    }

    private void attack(EntityActor targetActor) {
	this.targetedActor = targetActor;
	
	Target target = new Target(targetActor);
	this.attack.attackTarget(target, false, this.allowMovement && this.stance != UnitStance.DEFEND);
    }

    private EntityActor scanForTarget(EntityActor currentTarget) {
	float range = (this.scanRadius > 0) ? this.scanRadius : this.attack.getMaxRange() - this.RANGE_TOLERANCE;
    
	if (this.self.isIdle() || currentTarget == null || !new Target(currentTarget).isInRange(this.self.getPosition(), range)) {
	    if (--this.nextScanTime <= 0) {
		this.nextScanTime = 0;
		return this.chooseTarget(range);
	    }
	}
	
	return currentTarget;
    }
    
    private EntityActor chooseTarget(float rangeInCells) {
	this.nextScanTime = World.getRandomInt(this.minimumScanInterval, this.maximumScanInterval);

	// Null-safety: aircraft or units without an owner can't acquire targets
	if (this.self == null || this.self.owner == null || this.self.owner.world == null) {
	    return null;
	}

        self.owner.enemies = new ArrayList<>();
	for (Player p : self.owner.world.getPlayers()) {
	    if (p.isEnemyFor(self.owner)) {
		self.owner.enemies.add(p);
	    }
	}
	ArrayList<EntityActor> actorsInRange = new ArrayList<>();
	for (Player enemy : this.self.owner.enemies) {
	    actorsInRange.addAll(this.self.owner.findClosestEnemy(this.self.getPosition(), enemy, rangeInCells * 24.0f - this.RANGE_TOLERANCE * 24.0f));
	}
	
	// Choose closest hostile actor that we can use our weapons against it
	EntityActor bestTarget = null;
	for (EntityActor e : actorsInRange) {
	    if (!e.isFrendlyTo(this.self) && this.attack.hasAnyValidWeapons(new Target(e))) { // Is this actor hostile and we can use our weapons against it?
		
		// Choose it as best if it closest to us or not was chosen before
		if (bestTarget == null || e.getPosition().distanceToSq(this.self.getPosition()) < bestTarget.getPosition().distanceToSq(this.self.getPosition())) {
		    bestTarget = e;
		}
	    }
	}
	
	return bestTarget;
    }
}
