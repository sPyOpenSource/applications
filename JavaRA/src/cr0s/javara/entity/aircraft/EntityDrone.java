package cr0s.javara.entity.aircraft;
import cr0s.javara.entity.actor.EntityActor;

import cr0s.javara.combat.Armament;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.combat.attack.AutoTarget;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.combat.weapon.WeaponM1Carabine;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IHaveCost;
import cr0s.javara.entity.building.soviet.EntityAirField;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.InputAttributes;
import cr0s.javara.order.Order;
import cr0s.javara.order.OrderTargeter;
import cr0s.javara.order.Target;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.resources.ShpTexture;
import cr0s.javara.util.Pos;

import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

/**
 * A fast, cheap reconnaissance/attack drone aircraft.
 * Built from an Air Field. Can engage ground targets with its onboard cannon.
 * @author Cr0s
 */
public class EntityDrone extends EntityAircraft implements IHaveCost, ICanAttack {
    private final AttackAircraft attack;
    /** Ticks spent idle in the air; after a while the drone lands at home. */
    private int idleTicks;
    private static final int IDLE_TICKS_BEFORE_LANDING = 120;

    @Override
    protected boolean loitersWhenIdle() {
	return true;
    }
    private final AutoTarget autoTarget;
    
    // The air field this drone was deployed from (one drone per airport)
    private EntityAirField homeBase;
    
    public EntityDrone(Pos x) {
	super(x, 56, 56);

	ShpTexture tex = ResourceManager.getInstance().getConquerTexture("yak.shp");
	if (tex != null) {
	    setImageView(new ImageView(SwingFXUtils.toFXImage(tex.getAsImage(0, null), null)));
	    getImages().add(getImageView().getImage());
	}

	setHp(100);
	setMaxHp(100);
	setDamagePerSecond(35);

	name = "drone";

	this.unitProductionAlingment = Alignment.SOVIET;
	this.requiredToBuild.add(EntityAirField.class);

	// The air field this drone was deployed from (one drone per airport)
	this.homeBase = null;

	// Attack setup - drone engages ground targets with a forward-mounted cannon
	this.attack = new AttackAircraft(this, 30);
	Armament arma = new Armament(this, new WeaponM1Carabine());
	arma.addBarrel(new Pos(0, 0), 0);
	this.attack.addArmament(arma);

	this.autoTarget = new AutoTarget(this, this.attack);

	this.ordersList.addAll(this.attack.getOrders());
    }

    /** Start parked on the home runway and take off. */
    public void launchFrom(EntityAirField af) {
	this.setHomeBase(af);
	this.parkAtRunwayStart(af);
	this.queueActivity(new Takeoff(this, af));
    }

    public EntityAirField getHomeBase() {
	return this.homeBase;
    }

    /** The art points north, so rotate it a quarter turn past the heading. */
    @Override
    protected void updateSprite() {
	super.updateSprite();
	if (getImageView() != null) {
	    getImageView().setRotate(Math.toDegrees(getHeading()) + 90);
	}
    }

    @Override
    public double getTurnRateDegrees() {
	return 8.0;
    }

    // ---- Fuel ----

    /** Longest a drone may stay in the air (ticks, about 60 a second): 45 s. */
    public static final int MAX_AIR_TICKS = 45 * 60;
    /** Extra ticks allowed for lining up and landing on the runway. */
    private static final int LANDING_ALLOWANCE_TICKS = 4 * 60;
    /** Ticks on the runway to refill an empty tank (9 s); a part-empty tank takes less. */
    public static final int REFUEL_TICKS = 9 * 60;
    private static final int REFUEL_PER_TICK = Math.max(1, MAX_AIR_TICKS / REFUEL_TICKS);
    private int airTicks;
    private boolean returningToRefuel;

    /** Parked after landing with fuel still to take on: orders wait until it is full. */
    public boolean isRefuelling() {
	return !this.airborne && this.airTicks > 0 && !(this.currentActivity instanceof Land);
    }

    /** Ticks flown since the drone last landed. */
    public int getAirTicks() {
	return this.airTicks;
    }

    public boolean isReturningToRefuel() {
	return this.returningToRefuel;
    }

    /** Ticks it would take to fly home from here and land. */
    private int ticksToGetHome() {
	if (this.homeBase == null) {
	    return 0;
	}
	Pos home = this.homeBase.getPosition();
	Pos me = this.getPosition();
	double dist = Math.hypot(home.getX() - me.getX(), home.getY() - me.getY());
	return (int) (dist / this.getFlySpeed()) + LANDING_ALLOWANCE_TICKS;
    }

    /** A live air field of ours to land on: the home base, or another with a free slot. */
    private boolean findAirField() {
	if (this.homeBase != null && !this.homeBase.isDead()) {
	    return true;
	}
	if (this.owner == null) {
	    return false;
	}
	for (Entity e : this.owner.entities) {
	    if (e instanceof EntityAirField af && !af.isDead() && af.canDeployDrone()) {
		af.droneDeployed();
		this.homeBase = af;
		return true;
	    }
	}
	return false;
    }

    /** Burns fuel in the air, refuels on the ground and heads home in time to land. */
    private void updateFuel() {
	if (!this.airborne) {
	    // On the runway: the tank is refilled once the drone has stopped (see updateEntity).
	    this.returningToRefuel = false;
	    return;
	}
	this.airTicks++;
	if (this.currentActivity instanceof Land) {
	    return;
	}
	if (!findAirField()) {
	    if (this.airTicks >= MAX_AIR_TICKS) {
		// Nowhere to land: out of fuel, the drone comes down.
		this.owner.world.spawnExplosionAt(this.getPosition(), "veh-hit2.shp");
		this.setHp(0);
		this.setDead();
	    }
	    return;
	}
	if (this.returningToRefuel || this.airTicks + ticksToGetHome() >= MAX_AIR_TICKS) {
	    // Running low (or a new order pulled it away): break off and go land.
	    this.returningToRefuel = true;
	    this.cancelActivity();
	    this.currentActivity = null;
	    this.attack.cancelAttack();
	    this.attack.isAttacking = false;
	    this.queueActivity(new Land(this, this.homeBase));
	}
    }

    // ---- Suicide attack ----

    /** At or below this share of its HP, a drone dives into what it is attacking. */
    public static final double DIVE_AT_HP_FRACTION = 0.35;
    private boolean diving;

    public boolean isDiving() {
	return this.diving;
    }

    /**
     * Whether to fly into this target instead of strafing it: buildings (the
     * gun barely scratches them), or anything once the drone is badly hurt
     * and would be lost anyway.
     */
    public boolean wantsToDiveAt(Target tgt) {
	if (tgt == null || !(tgt.getTargetEntity() instanceof EntityActor)) {
	    return false;
	}
	if (tgt.getTargetEntity() instanceof cr0s.javara.entity.building.EntityBuilding b
		&& !(b instanceof cr0s.javara.entity.building.common.EntityWall)) {
	    return true;
	}
	return this.getHp() <= this.getMaxHp() * DIVE_AT_HP_FRACTION;
    }

    /** The dive activity at this target; the drone is lost when it hits. */
    public KamikazeDive beginDive(Target tgt) {
	this.diving = true;
	return new KamikazeDive(this, tgt);
    }

    /** Starts a dive now, dropping whatever the drone was doing. */
    public boolean diveAt(Target tgt) {
	if (this.diving || this.isDead() || tgt == null || !tgt.isValidFor(this)) {
	    return false;
	}
	this.cancelActivity();
	this.currentActivity = null;
	this.attack.isAttacking = false;
	this.queueActivity(beginDive(tgt));
	return true;
    }

    @Override
    public void updateEntity(long delta) {
	if (!this.isDead() && this.isRefuelling()) {
	    // Parked and refuelling: no takeoff until the tank is full.
	    this.airTicks = Math.max(0, this.airTicks - REFUEL_PER_TICK);
	    return;
	}
	super.updateEntity(delta);
	// Hurt badly while strafing: turn the run into a dive at the same target.
	if (!this.diving && !this.isDead() && this.currentActivity instanceof AttackRun run
		&& this.getHp() <= this.getMaxHp() * DIVE_AT_HP_FRACTION) {
	    this.diveAt(run.getTarget());
	}
	// Dead after the hit, or diving: no more targeting, landing or strafing.
	if (this.isDead() || this.diving) {
	    return;
	}

	this.updateFuel();
	if (this.isDead() || this.returningToRefuel) {
	    return; // heading home: no new targets on the way
	}

	// Nothing to do in the air for a while: go home and land.
	if (this.isIdle() && this.airborne && this.homeBase != null && !this.homeBase.isDead()) {
	    if (++this.idleTicks > IDLE_TICKS_BEFORE_LANDING) {
		this.idleTicks = 0;
		this.queueActivity(new Land(this, this.homeBase));
	    }
	} else {
	    this.idleTicks = 0;
	}

	if (this.attack != null) {
	    this.attack.update(delta);
	    if (this.autoTarget != null) {
		this.autoTarget.update(delta);
	    }
	}
    }

    /** Set the air field this drone was deployed from (one drone per airport). */
    public void setHomeBase(EntityAirField eb) {
	this.homeBase = eb;
    }

    /**
     * When the drone dies, free the drone slot on its home air field so another
     * drone can be deployed from there.
     */
    @Override
    public void setDead() {
	if (this.homeBase != null) {
	    this.homeBase.droneDestroyed();
	    this.homeBase = null;
	}
	super.setDead();
    }

    @Override
    public float getMoveSpeed() {
	return 1.5f; // 5 ticks per cell
    }

    @Override
    public int getMinimumEnoughRange() {
	return 3;
    }

    @Override
    public boolean canEnterCell(Pos cellPos) {
	return true;
    }

    @Override
    public int getWaitAverageTime() {
	return 1;
    }

    @Override
    public int getWaitSpreadTime() {
	return 1;
    }

    @Override
    public StackPane renderEntity() {
	if (getImageView() == null) {
	    ShpTexture tex = ResourceManager.getInstance().getConquerTexture("yak.shp");
	    if (tex != null) {
		setImageView(new ImageView(SwingFXUtils.toFXImage(tex.getAsImage(0, null), null)));
		getImages().add(getImageView().getImage());
	    }
	}
        updateSprite();
	StackPane combined = new StackPane();
	combined.getChildren().add(getImageView());
	return combined;
    }

    @Override
    public int getBuildingCost() {
	return 25;
    }

    @Override
    public Order issueOrder(Entity self, OrderTargeter targeter, Target target, InputAttributes ia) {
	if (super.issueOrder(self, targeter, target, ia) == null) {
	    return this.attack.issueOrder(self, targeter, target, ia);
	}

	this.attack.cancelAttack();

	return super.issueOrder(self, targeter, target, ia);
    }

    @Override
    public void resolveOrder(Order order) {
	if (order.orderString.equals("Attack") || order.orderString.equals("Stop")) {
	    this.attack.resolveOrder(order);
	} else {
	    super.resolveOrder(order);
	}
    }

    @Override
    public AttackBase getAttackStrategy() {
	return this.attack;
    }
}
