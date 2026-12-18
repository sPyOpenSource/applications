package cr0s.javara.entity.aircraft;

import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.actor.activity.activities.Move;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.order.Order;
import cr0s.javara.util.Pos;
import cr0s.javara.util.RotationUtil;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;

public abstract class EntityAircraft extends MobileEntity {

    /** Direction of flight in radians, screen axes: 0 = east, PI/2 = south. NaN until first set. */
    protected double heading = Double.NaN;
    /** False while parked or rolling on a runway. */
    public boolean airborne = true;
    /** Sprite scale: 1 in flight, smaller on the ground so climbing reads as growing. */
    protected double altitudeScale = 1.0;
    public static final double GROUND_SCALE = 0.65;

    public EntityAircraft(Pos pos,
	    float aSizeWidth, float aSizeHeight) {
	super(pos, aSizeWidth, aSizeHeight);
	if (this.ordersList == null) {
	    this.ordersList = new java.util.ArrayList<>();
	}
	try {
	    this.ordersList.add(new cr0s.javara.order.MoveOrderTargeter(this));
	} catch (Throwable t) {
	    // ignore
	}
    }

    @Override
    public void resolveOrder(Order order) {
	if (order != null && order.orderString != null && order.orderString.equals("Move") && order.targetPosition != null) {
	    if (!order.isQueued) {
		try {
		    this.cancelActivity();
		} catch (Throwable t) {
		}
	    }
	    this.moveTo(order.targetPosition);
	    return;
	}
	if (order != null && order.orderString != null && (order.orderString.equals("Attack") || order.orderString.equals("Stop"))) {
	    // Handled by subclasses that implement ICanAttack
	    return;
	}
	try {
	    super.resolveOrder(order);
	} catch (Throwable t) {
	    // fallback
	    if (order != null && order.orderString != null && order.orderString.equals("Move") && order.targetPosition != null) {
		this.moveTo(order.targetPosition);
	    }
	}
    }

    @Override
    public void moveTo(Pos destCell) {
	this.moveTo(destCell, null);
    }

    @Override
    public void moveTo(Pos destCell, EntityBuilding ignoreBuilding) {
	if (destCell == null) {
	    return;
	}
	if (this.goal == null) {
	    this.goal = new Pos(destCell.getX(), destCell.getY());
	} else {
	    this.goal.setX(destCell.getX());
	    this.goal.setY(destCell.getY());
	}
	if (this.currentActivity instanceof Fly) {
	    this.currentActivity.cancel();
	}
	this.queueActivity(new Fly(this, destCell, getMinimumEnoughRange() * 24.0));
    }

    // ---- flight model ----

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);
	// Planes can't hang still in the air: with nothing to do, circle.
	if (this.isIdle() && this.airborne && this.loitersWhenIdle()) {
	    this.setHeading(this.getHeading() + Math.toRadians(this.getTurnRateDegrees()) * 0.5);
	    this.advance(this.getFlySpeed() * 0.7);
	}
    }

    /** Whether an idle aircraft circles (planes) rather than hovers (balloons). */
    protected boolean loitersWhenIdle() {
	return false;
    }

    /** How fast the aircraft can turn, in degrees per tick. */
    public double getTurnRateDegrees() {
	return 6.0;
    }

    /** Cruise speed in pixels per tick, on the same scale as ground units (see Move). */
    public double getFlySpeed() {
	int ticksPerCell = Math.max(Move.MIN_TICKS_PER_CELL, (int) (20 - 10 * getMoveSpeed()));
	return 24.0 / ticksPerCell;
    }

    /** Radius of the tightest circle the aircraft can fly at cruise speed, in pixels. */
    public double getTurnRadius() {
	return getFlySpeed() / Math.toRadians(getTurnRateDegrees());
    }

    public double getHeading() {
	if (Double.isNaN(this.heading)) {
	    // facing 0 = north, counting anticlockwise in 32 steps
	    this.heading = -Math.PI / 2 - this.currentFacing * (2 * Math.PI / 32);
	}
	return this.heading;
    }

    public void setHeading(double radians) {
	this.heading = Math.atan2(Math.sin(radians), Math.cos(radians));
	Pos c = this.getPosition();
	this.currentFacing = RotationUtil.getRotationFromXY(c.getX(), c.getY(),
		c.getX() + Math.cos(this.heading) * 100, c.getY() + Math.sin(this.heading) * 100) % 32;
	this.updateSprite();
    }

    /** Signed smallest angle from the current heading to the given direction. */
    public double angleTo(double x, double y) {
	Pos c = this.getPosition();
	double want = Math.atan2(y - c.getY(), x - c.getX());
	double d = want - getHeading();
	return Math.atan2(Math.sin(d), Math.cos(d));
    }

    /** Turn towards a point (limited by the turn rate), then fly forward. Returns the distance left. */
    public double steerTowards(double x, double y, double speed) {
	double turn = Math.toRadians(getTurnRateDegrees());
	double d = angleTo(x, y);
	setHeading(getHeading() + Math.max(-turn, Math.min(turn, d)));
	advance(speed);
	Pos c = this.getPosition();
	return Math.hypot(x - c.getX(), y - c.getY());
    }

    /** Fly straight ahead. */
    public void advance(double speed) {
	Pos c = this.getPosition();
	setCenter(c.getX() + Math.cos(getHeading()) * speed, c.getY() + Math.sin(getHeading()) * speed);
    }

    public void setCenter(double x, double y) {
	this.setPos(new Pos(x - this.boundingBox.getWidth() / 2, y - this.boundingBox.getHeight() / 2));
    }

    public void setAirborne(boolean inTheAir) {
	this.airborne = inTheAir;
	this.updateSprite();
    }

    public void setAltitudeScale(double s) {
	this.altitudeScale = s;
	this.updateSprite();
    }

    /** Drawn above everything with the default view order (0): terrain, buildings, ground units. */
    public static final double VIEW_ORDER_AIRBORNE = -2;
    /** Parked or rolling on a runway: still above the air field it sits on. */
    public static final double VIEW_ORDER_GROUND = -1;

    /** Point the sprite along the heading; subclasses know how their art is drawn. */
    protected void updateSprite() {
	if (this.getImageView() != null) {
	    this.getImageView().setScaleX(this.altitudeScale);
	    this.getImageView().setScaleY(this.altitudeScale);
	    // Scene nodes draw in the order entities spawned, so anything built
	    // after an aircraft covered it. Lower view order draws on top.
	    this.getImageView().setViewOrder(this.airborne ? VIEW_ORDER_AIRBORNE : VIEW_ORDER_GROUND);
	}
    }

    /** Runway centre line of an air field: start point, end point, y. */
    static double[] runway(EntityBuilding af) {
	double y = af.boundingBox.getY() + af.boundingBox.getHeight() * 0.55;
	return new double[] { af.boundingBox.getX() + 10, af.boundingBox.getX() + af.boundingBox.getWidth() - 6, y };
    }

    /** Put the aircraft at the start of a runway, on the ground, pointing down it. */
    public void parkAtRunwayStart(EntityBuilding af) {
	double[] r = runway(af);
	this.altitudeScale = GROUND_SCALE;
	this.setAirborne(false);
	this.setCenter(r[0], r[2]);
	this.setHeading(0);
    }

    /**
     * A straight line from the aircraft to the goal, one point per cell.
     * Move starts reading a path at index 1 because index 0 is the unit's own
     * position; the old path held only the goal, so Move found nothing to
     * follow and aircraft never left their airfield. Points are pixel
     * positions of the aircraft's top-left corner, so the aircraft ends up
     * centred on the goal.
     */
    @Override
    public Path findPathFromTo(MobileEntity e, Pos aGoalX) {
	Path path = new Path();
	Pos goalPos = (aGoalX != null) ? aGoalX : this.goal;
	if (goalPos == null) {
	    return path;
	}

	double sx = this.boundingBox.getX();
	double sy = this.boundingBox.getY();
	double gx = goalPos.getX() - this.sizeWidth / 2;
	double gy = goalPos.getY() - this.sizeHeight / 2;

	path.getElements().add(new MoveTo(sx, sy));

	double dx = gx - sx;
	double dy = gy - sy;
	int steps = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy) / 24.0);
	for (int i = 1; i <= steps; i++) {
	    path.getElements().add(new MoveTo(sx + dx * i / steps, sy + dy * i / steps));
	}
	return path;
    }

    @Override
    public boolean canEnterCell(Pos cellPos) {
	try {
	    if (this.owner != null && this.owner.world != null && this.owner.world.getMap() != null) {
		return this.owner.world.getMap().isInMap(cellPos);
	    }
	} catch (Throwable t) {
	}
	return true;
    }

    @Override
    public int getMinimumEnoughRange() {
	return 0;
    }

    @Override
    public float getMoveSpeed() {
	return 1.3f; // 7 ticks per cell; see Move
    }

    @Override
    public int getWaitAverageTime() {
	return 0;
    }

    @Override
    public int getWaitSpreadTime() {
	return 0;
    }

    @Override
    public Activity moveToRange(Pos cellPos, int range) {
	return new Fly(this, cellPos, range * 24.0);
    }

    protected Pos flyStep(int facing) {
	if (this.getPosition() == null) {
	    return new Pos(0, 0);
	}
	return new Pos(-1, -1, this.getPosition().getZ()).rotate2D(RotationUtil.facingToAngle(facing, this.getMaxFacings())).mul(this.getMoveSpeed());
    }
    
    public boolean canLand(Pos cellPos) {
	try {
	    if (this.owner == null) {
		return false;
	    }
	    if (this.owner.world == null || this.owner.world.getMap() == null) {
		return false;
	    }
	    if (!this.owner.world.getMap().isInMap(cellPos)) {
		return false;
	    }
	    if (this.owner.world.blockingEntityMap == null) {
		return false;
	    }
	    return this.owner.world.blockingEntityMap.isAnyUnitInCell(cellPos);
	} catch (Throwable t) {
	    return false;
	}
    }
    
}
