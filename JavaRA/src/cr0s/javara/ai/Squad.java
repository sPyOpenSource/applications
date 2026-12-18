package cr0s.javara.ai;

import java.util.ArrayList;

import cr0s.javara.ai.Squad.SquadType;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.order.Order;
import cr0s.javara.order.Target;
import cr0s.javara.util.Pos;

public class Squad {
    public enum SquadType { ASSAULT, AIR, RUSH, PROTECTION, DEFENSIVE, HARVEST, CONSTRUCTION, EXPLORATION };
    public enum Formation { LINE, WEDGE, COLUMN, BOX }
    
    private Formation currentFormation;
    private Target target;
    private AIPlayer bot;
    private SquadType type;
    
    private ArrayList<EntityActor> units = new ArrayList<>();
    private StateMachine fsm;
    private int initialStrength;
    private int desiredSize;

    /**
     * While true (the squad is gathering at a rally point), setTarget() only
     * remembers the target and does not send units at it, so the squad
     * attacks together instead of trickling in one by one.
     */
    private boolean holdOrders;
    
    public Squad(AIPlayer bot, SquadType type) {
	this(bot, type, null);
    }
    
    public Squad(AIPlayer bot, SquadType type, EntityActor target) {
	this.target = new Target(target);
	
	this.bot = bot;
	this.type = type;
	
	this.fsm = new StateMachine();
	this.desiredSize = Math.max(1, bot.squadSize);
    }
    
    public void adoptFormation(Formation f) {  }
    public void maintainCohesion() {  }
    
    public boolean isValid() {
	return !this.units.isEmpty() && this.units.stream().anyMatch(u -> !u.isDead());
    }

    public void removeDeadAndNotOwnUnits() {
	ArrayList<EntityActor> newUnits = new ArrayList<>();
	
	for (EntityActor a : this.units) {
	    if (!a.isDead() && a.owner == bot) {
		newUnits.add(a);
	    }
	}
	
	this.units = newUnits;
    }

    public SquadType getType() {
	return this.type;
    }

    public void update() {
	if (this.units.isEmpty()) {
	    return;
	}

	this.removeDeadAndNotOwnUnits();

	if (this.units.isEmpty()) {
	    return;
	}

	if (this.fsm.getCurrentState() != null) {
	    this.fsm.update(this);
	    return;
	}

	legacyUpdate();
    }

    private void legacyUpdate() {
	if (!this.targetIsValid()) {
	    ArrayList<EntityActor> enemies = this.bot.findClosestEnemy(this.units.get(0).getPosition());
	    if (!enemies.isEmpty()) {
		this.setTarget(enemies.get(0));
	    }
	    return;
	}

	this.orderAttack(true);
    }

    public void addUnit(EntityActor a) {
	this.units.add(a);
	this.initialStrength = Math.max(this.initialStrength, this.getLivingCount());
    }

    public int getLivingCount() {
	int living = 0;
	for (EntityActor unit : this.units) {
	    if (!unit.isDead()) {
		living++;
	    }
	}
	return living;
    }

    public int getInitialStrength() {
	return this.initialStrength;
    }

    public int getDesiredSize() {
	return this.desiredSize;
    }

    public double healthRatio() {
	int hp = 0;
	int maxHp = 0;
	for (EntityActor unit : this.units) {
	    if (unit.isDead()) {
		continue;
	    }
	    hp += unit.getHp();
	    maxHp += Math.max(1, unit.getMaxHp());
	}
	return maxHp == 0 ? 0.0 : hp / (double) maxHp;
    }

    public double casualtyRatio() {
	if (this.initialStrength <= 0) {
	    return 0.0;
	}
	double ratio = 1.0 - (this.getLivingCount() / (double) this.initialStrength);
	return Math.max(0.0, Math.min(1.0, ratio));
    }

    public boolean shouldRetreat() {
	return this.healthRatio() <= this.bot.retreatHealthPercent / 100.0
		|| this.casualtyRatio() >= this.bot.retreatCasualtyPercent / 100.0;
    }

    public void markRegrouped() {
	this.initialStrength = this.getLivingCount();
    }

    public boolean targetIsValid() {
	return !this.units.isEmpty() && this.target.isValidFor(this.units.get(0));
    }

    public void setTarget(EntityActor tgt) {
	this.target = new Target(tgt);
	if (this.holdOrders) {
	    return;
	}
	this.orderAttack(false);
    }

    /**
     * Sends members at the current target: Attack when a weapon can hit it,
     * otherwise Move to it.
     * @param onlyIdle only order members that have nothing to do
     */
    private static final int ALT_TARGET_RADIUS_CELLS = 12;

    private EntityActor nearestHittableEnemy(EntityActor u, AttackBase ab, int radiusCells) {
	EntityActor best = null;
	double bestD = radiusCells * 24.0;
	for (EntityActor e : this.bot.enemyActors()) {
	    double d = e.getPosition().distanceTo(u.getPosition());
	    if (d < bestD && ab.chooseArmamentForTarget(new Target(e)) != null) {
		best = e;
		bestD = d;
	    }
	}
	return best;
    }

    public void orderAttack(boolean onlyIdle) {
	if (!(this.target.getTargetEntity() instanceof EntityActor tgt) || tgt.isDead()) {
	    return;
	}
	for (EntityActor u : this.units) {
	    if (u.isDead() || (onlyIdle && !u.isIdle())) {
		continue;
	    }
	    if (u instanceof ICanAttack iCanAttack && iCanAttack.getAttackStrategy() != null
		    && !iCanAttack.getAttackStrategy().armaments.isEmpty()) {
		AttackBase ab = (AttackBase) iCanAttack.getAttackStrategy();
		if (ab.chooseArmamentForTarget(new Target(tgt)) != null) {
		    u.resolveOrder(new Order("Attack", u, null, tgt));
		} else if (u.isIdle()) {
		    // Armed, but not against this target (e.g. a drone's gun
		    // against a Dragon). Moving onto it only parks the unit under
		    // something it can't shoot, so fight the nearest enemy it can
		    // hit instead, or stay put.
		    EntityActor alt = nearestHittableEnemy(u, ab, ALT_TARGET_RADIUS_CELLS);
		    if (alt != null) {
			u.resolveOrder(new Order("Attack", u, null, alt));
		    }
		}
	    } else {
		u.resolveOrder(new Order("Move", u, tgt.getCellPosition()));
	    }
	}
    }

    public Target getTarget() {
	return this.target;
    }

    public boolean isHoldingOrders() {
	return this.holdOrders;
    }

    public void setHoldOrders(boolean hold) {
	this.holdOrders = hold;
    }

    /** Average position of the living members, or null if none are alive. */
    public Pos getCenter() {
	double x = 0, y = 0;
	int n = 0;
	for (EntityActor u : this.units) {
	    if (u.isDead()) {
		continue;
	    }
	    Pos p = u.getPosition();
	    x += p.getX();
	    y += p.getY();
	    n++;
	}
	return n == 0 ? null : new Pos(x / n, y / n);
    }

    public void clearTarget() {
	this.target = new Target((EntityActor) null);
    }
    
    public AIPlayer getBot() {
	return this.bot;
    }

    public ArrayList<EntityActor> getUnits() {
	return this.units;
    }
    
    public StateMachine getFsm() {
	return this.fsm;
    }
}
