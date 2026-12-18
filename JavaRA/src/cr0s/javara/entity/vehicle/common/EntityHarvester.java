package cr0s.javara.entity.vehicle.common;

import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IHaveCost;
import cr0s.javara.entity.IPips;
import cr0s.javara.entity.ISelectable;
import cr0s.javara.entity.IShroudRevealer;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.activities.Wait;
import cr0s.javara.entity.actor.activity.activities.harvester.DeliverResources;
import cr0s.javara.entity.actor.activity.activities.harvester.DropResources;
import cr0s.javara.entity.actor.activity.activities.harvester.FindResources;
import cr0s.javara.entity.actor.activity.activities.harvester.FinishDrop;
import cr0s.javara.entity.actor.activity.activities.harvester.HarvestResource;
import cr0s.javara.entity.building.common.EntityProc;
import cr0s.javara.entity.building.common.EntityWarFactory;
import cr0s.javara.entity.vehicle.EntityVehicle;

import cr0s.javara.main.GUI;
import cr0s.javara.order.InputAttributes;
import cr0s.javara.order.Order;
import cr0s.javara.order.OrderTargeter;
import cr0s.javara.order.Target;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.ui.cursor.CursorType;
import cr0s.javara.util.Pos;
import cr0s.javara.util.RotationUtil;
import cr0s.javara.util.SpriteSheet;

import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import java.util.HashMap;

public class EntityHarvester extends EntityVehicle implements ISelectable, IShroudRevealer, IPips, IHaveCost {

    private final String TEXTURE_NAME = "harv.shp";
    private final SpriteSheet texture;

    private final int ROTATION_START_TEXTURE_INDEX = 0;
    private final int ROTATION_END_TEXTURE_INDEX = 31;
    private final int MAX_ROTATION = 32;	
    private final int BUILD_ROTATION = 12;

    private final float MOVE_SPEED = 0.5f;
    private static final int TEXTURE_WIDTH = 48;
    private static final int TEXTURE_HEIGHT = 48;
    private static final int SHROUD_REVEALING_RANGE = 5;

    private static final int WAIT_FOR_BLOCKER_AVERAGE_TIME_TICKS = 30;
    private static final int WAIT_FOR_BLOCKER_TIME_SPREAD_TICKS = 10;
    private static final int PIP_COUNT = 7;

    private final int updateTicks = 0;
    private final boolean isHarvesting = false;

    public EntityProc linkedProc;
    public Pos lastOrderPoint;
    public Pos lastHarvestedPoint;

    public static final int SEARCH_RADIUS_FROM_PROC = 30;
    public static final int SEARCH_RADIUS_FROM_ORDER = 25;

    private static final int CAPACITY = 20;
    public static final int LOAD_TICKS_PER_BALE = 7;

    private final HashMap<Integer, Integer> contents;
    private int harvestingFrame;

    private final static int HARVESTING_FRAMES = 8;
    private final static int HARVESTING_FRAMES_DELAY_TICKS = 3;
    // harv.shp: 0-31 driving (one per facing), 32-95 harvesting (8 directions
    // x 8 frames of the scoop), 96-110 unloading at the refinery.
    private final static int HARVESTING_FIRST_FRAME = 32;
    private final static int DROPPING_FIRST_FRAME = HARVESTING_FIRST_FRAME + 8 * 8;
    private int harvestingTicks = HARVESTING_FRAMES_DELAY_TICKS;

    public final static int DROPPING_FRAMES = 15;
    public final static int DROPPING_FRAMES_DELAY_TICKS = 2;
    
    private static final int MAX_FACINGS = 8;
    private int droppingTicks = DROPPING_FRAMES_DELAY_TICKS;
    private int droppingFrame;
    private final int BUILDING_COST = 1100;

    public EntityHarvester(Pos pos) {
	super(pos, TEXTURE_WIDTH, TEXTURE_HEIGHT);

	//boundingBox.setBounds(posX + 6, posY - 6, (TEXTURE_WIDTH / 2), (TEXTURE_HEIGHT / 2));
	texture = new SpriteSheet(ResourceManager.getInstance().getConquerTexture(TEXTURE_NAME).getAsCombinedImage(null), TEXTURE_WIDTH, TEXTURE_HEIGHT);

	this.setHp(600);
	this.setMaxHp(600);

	this.contents = new HashMap<>();

	this.ordersList.add(new HarvestTargeter(this));
	this.ordersList.add(new DeliverTargeter(this));
	
	this.setName("harv");
	
	this.requiredToBuild.add(EntityWarFactory.class);
	this.requiredToBuild.add(EntityProc.class);
    }

    @Override
    public void updateEntity(long delta) {
	super.updateEntity(delta);

	if (this.isHarvestingNow()) {
	    if (--this.harvestingTicks <= 0) {
		this.harvestingTicks = EntityHarvester.HARVESTING_FRAMES_DELAY_TICKS;
		this.harvestingFrame = (this.harvestingFrame + 1) % EntityHarvester.HARVESTING_FRAMES;
	    }
	} else if (this.isUnloadingNow() && this.currentActivity instanceof DropResources) {
	    // Tip the bin up, then keep shaking the last few frames while ore pours out.
	    if (--this.droppingTicks <= 0) {
		this.droppingTicks = EntityHarvester.DROPPING_FRAMES_DELAY_TICKS;
		this.droppingFrame++;
		if (this.droppingFrame >= EntityHarvester.DROPPING_FRAMES) {
		    this.droppingFrame = EntityHarvester.DROPPING_FRAMES - 5;
		}
	    }
	} else if (this.isUnloadingNow() && this.currentActivity instanceof FinishDrop) {
	    // Lower the bin again: play the sequence backwards.
	    if (--this.droppingTicks <= 0) {
		this.droppingTicks = EntityHarvester.DROPPING_FRAMES_DELAY_TICKS;
		this.droppingFrame = Math.max(0, this.droppingFrame - 1);
	    }
	} else {
	    this.harvestingFrame = 0;
	    this.droppingFrame = 0;
	    this.droppingTicks = EntityHarvester.DROPPING_FRAMES_DELAY_TICKS;
	}

	// This used to reset the sprite to a driving frame every tick, so the
	// harvesting and unloading frames were never seen.
	if (getImageView() != null) {
	    getImageView().setViewport(texture.getSubImage(0, this.currentFrameIndex()).getViewport());
	}
    }

    /** Scooping ore: between loads (Wait) or taking one (HarvestResource). */
    private boolean isHarvestingNow() {
	return (this.currentActivity instanceof Wait && this.currentActivity.nextActivity instanceof HarvestResource)
		|| this.currentActivity instanceof HarvestResource;
    }

    /** Parked at the refinery facing its dock, tipping ore out. */
    private boolean isUnloadingNow() {
	return this.currentFacing == EntityProc.HARV_FACING
		&& (this.currentActivity instanceof DropResources || this.currentActivity instanceof FinishDrop);
    }

    /** Frame of harv.shp to show for what the harvester is doing now. */
    public int currentFrameIndex() {
	if (this.isHarvestingNow()) {
	    // 8 harvesting directions; facing 31 rounds up to 8, which is north again.
	    int dir = RotationUtil.quantizeFacings(this.currentFacing, EntityHarvester.MAX_FACINGS) % EntityHarvester.MAX_FACINGS;
	    return HARVESTING_FIRST_FRAME + HARVESTING_FRAMES * dir + this.harvestingFrame;
	}
	if (this.isUnloadingNow()) {
	    return DROPPING_FIRST_FRAME + Math.max(0, Math.min(DROPPING_FRAMES - 1, this.droppingFrame));
	}
	return this.currentFacing % this.MAX_ROTATION;
    }

    @Override
    public StackPane renderEntity() {
	//super.renderEntity(g);
        ImageView view;
	if (GUI.DEBUG_MODE) {
	    //g.setLineWidth(1);
	    //g.setColor(owner.playerColor);
	    //g.draw(boundingBox);
	    //g.drawOval(posX - 1, posY - 1, this.boundingBox.getWidth() + 1, this.boundingBox.getHeight() + 1);
	}

	//double tx = this.getTextureX();
	//double ty = this.getTextureY();

	//texture.startUse();

	view = texture.getSubImage(0, this.currentFrameIndex());

	//texture.endUse();

	//drawPath(g);
        view.setX(boundingBox.getX());
        view.setY(boundingBox.getY());
        setImageView(view);
        StackPane combined = new StackPane();
        combined.getChildren().add(view);
        return combined;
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
    public boolean shouldRenderedInPass(int passNum) {
	return passNum == 1;
    }

    @Override
    public float getMoveSpeed() {
	return this.MOVE_SPEED;
    }

    public double getTextureX() {
	return boundingBox.getX() - (TEXTURE_WIDTH / 2) + 18;
    }

    public double getTextureY() {
	return boundingBox.getY() - (TEXTURE_HEIGHT / 2) + 12; 
    }

    @Override
    public int getRevealingRange() {
	return EntityHarvester.SHROUD_REVEALING_RANGE;
    }

    @Override
    public Path findPathFromTo(MobileEntity e, Pos aGoal) {
	return owner.world.getVehiclePathfinder().findPathFromTo(this, aGoal);
    }

    @Override
    public int getMinimumEnoughRange() {
	return 3;
    }

    @Override
    public int getWaitAverageTime() {
	return EntityHarvester.WAIT_FOR_BLOCKER_AVERAGE_TIME_TICKS;
    }

    @Override
    public int getWaitSpreadTime() {
	return EntityHarvester.WAIT_FOR_BLOCKER_TIME_SPREAD_TICKS;
    }

    public void acceptResource(int resourceType) {
	if (!contents.containsKey(resourceType)) {
	    contents.put(resourceType, 1);
	} else {
	    int previousValue = contents.get(resourceType);
	    contents.remove(resourceType);
	    contents.put(resourceType, previousValue + 1);
	}
    }

    public boolean isFull() {
	return getCapacity() >= EntityHarvester.CAPACITY;
    }

    public boolean isEmpty() {
	return getCapacity() == 0;
    }

    public int getCapacity() {
	int sum = 0;

	for (Integer value : this.contents.values()) {
	    sum += value;
	}

	return sum;
    }

    public void clearContents() {
	if (this.linkedProc != null) {
	    for (int x : this.contents.keySet()) {
		this.linkedProc.acceptResources(((x == 1) ? 25 : 50) * this.contents.get(x));
	    }
	}

	this.contents.clear();
    }

    @Override
    public int getPipCount() {
	return EntityHarvester.PIP_COUNT;
    }

    @Override
    public Color getPipColorAt(int i) {
	int n = i * EntityHarvester.CAPACITY / EntityHarvester.PIP_COUNT;

	for (Integer x : this.contents.keySet()) {
	    int value = this.contents.get(x);

	    if (n < value) {
		return (x == 1) ? Color.YELLOW : Color.RED;
	    } else {
		n -= value;
	    }
	}

	return null;
    }

    @Override
    public Order issueOrder(Entity self, OrderTargeter targeter, Target target, InputAttributes ia) {
	if (targeter.orderString.equals("Harvest") && ia.mouseButton == 1) {
	    return new Order("Harvest", null, target.getTargetCell());
	} else if (targeter.orderString.equals("Deliver") && ia.mouseButton == 1) {
	    return new Order("Deliver", null, null, target.getTargetEntity());
	}

	return super.issueOrder(self, targeter, target, ia);
    }

    @Override
    public void resolveOrder(Order order) {
	super.resolveOrder(order);
	
	if (order.orderString.equals("Harvest")) {	    
	    cancelActivity();
	    
	    this.lastOrderPoint = order.targetPosition;
	    if (order.targetPosition != null) { // Is order is not from AI?
		this.moveTo(order.targetPosition);
	    }
	    
	    queueActivity(new FindResources());
	} else if (order.orderString.equals("Deliver")) {
	    Entity e = order.targetEntity;
	    
	    if (e != null && (e instanceof EntityProc)) {
		this.linkedProc = (EntityProc) e;
		
		if (isIdle() || (!(this.currentActivity instanceof DropResources) && !(this.currentActivity instanceof FinishDrop))) { 
		    cancelActivity();
		}
		
		queueActivity(new DeliverResources());
	    }
	}
    }    
    
    public EntityProc findClosestProc() {
	EntityProc closestProc = null;
	
	for (Entity e : owner.world.getEntitiesList()) {
	    if (e instanceof EntityProc && e.owner == this.owner) { // Check that is our ore refinery
		double distance = this.getCenterPos().distanceToSq(new Pos(e.boundingBox.getX() + e.boundingBox.getWidth()/2, e.boundingBox.getY() + e.boundingBox.getHeight()/2));
		if (closestProc == null || distance < this.getCenterPos().distanceToSq(new Pos(closestProc.boundingBox.getX() + closestProc.boundingBox.getWidth()/2, closestProc.boundingBox.getY() + closestProc.boundingBox.getHeight()/2))) {
		    closestProc = (EntityProc) e;
		}
	    }
	}
	
	return closestProc;
    }

    private class HarvestTargeter extends OrderTargeter {
	public HarvestTargeter(EntityActor ent) {
	    super("Harvest", 6, true, false, ent);
	}

	@Override
	public boolean canTarget(Entity self, Target target) {
	    return target.isCellTarget() && (self instanceof EntityHarvester) && (self.owner.getShroud() != null && self.owner.getShroud().isExplored(target.getTargetCell())) && !owner.world.getMap().getResourcesLayer().isCellEmpty(target.getTargetCell());
	}

	@Override
	public CursorType getCursorForTarget(Entity self, Target target) {
	    return CursorType.CURSOR_HARVEST;
	}
    }    

    private class DeliverTargeter extends OrderTargeter {
	public DeliverTargeter(EntityActor ent) {
	    super("Deliver", 6, true, false, ent);
	}

	@Override
	public boolean canTarget(Entity self, Target target) {
	    Entity e = target.getTargetEntity();

	    return !(e == null || !(e instanceof EntityProc) || !canEnterProc(self, target.getTargetEntity()));
	}

	private boolean canEnterProc(Entity self, Entity p) {
	    return (p != null) && (p instanceof EntityProc) && ((EntityProc) p).isFrendlyTo((EntityActor) self);
	}
	
	@Override
	public CursorType getCursorForTarget(Entity self, Target target) {
	    return canEnterProc(self, target.getTargetEntity()) ? CursorType.CURSOR_ENTER : CursorType.CURSOR_NO_ENTER;
	}
    }

    @Override
    public int getBuildingCost() {
	return this.BUILDING_COST;
    }      
}
