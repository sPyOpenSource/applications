package cr0s.javara.gameplay;

import cr0s.javara.entity.Entity;
import cr0s.javara.entity.INotifySelected;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityRocketTrooper;
import cr0s.javara.entity.infantry.EntityGrenadeTrooper;
import cr0s.javara.entity.vehicle.common.EntityMcv;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;

import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.OrderTargeter;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.render.shrouds.Shroud;
import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.util.Pos;
import cr0s.javara.combat.Warhead;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.LinkedList;
import javafx.scene.paint.Color;

public class Player {
    public String name;
    public ArrayList<Player> enemies;
    public Base base;

    public Color playerColor;
    public boolean canBuild, canTrainInfantry, canBuildVehicles, canBuildAirUnits, canBuildNavalUnits;
    public final World world;

    public LinkedList<Entity> selectedEntities = new LinkedList<>();
    public ConcurrentLinkedQueue<Entity> entities = new ConcurrentLinkedQueue<>();

    private Pos spawn;
    private final Alignment side;

    private Team team;
    private Shroud playerShroud;

    public Player(World w, String name, Alignment side, Color color) {
	this.name = name;
	this.side = side;
	this.playerColor = color;

	this.world = w;
	this.base = new Base(team, this);
	//this.playerShroud = new Shroud(w, this);
    }

    public Alignment getAlignment() {
	return this.side;
    }

    public Base getBase() {
	return this.base;
    }

    public void setTeam(Team t) {
	t.addPlayer(this);
	this.team = t;
    }

    public Shroud getShroud() {
	return this.playerShroud;
    }

    public void setShroud(Shroud s) {
	this.playerShroud = s;
    }

    public void setSpawn(Pos x) {
	this.spawn = x;
    }

    public Pos getPlayerSpawnPoint() {
	return spawn;
    }
    
    public ArrayList<EntityActor> findClosestEnemy(final Pos center, Player p, double r) {
	ArrayList<EntityActor> closest = new ArrayList<>();
        for(Player player : world.getPlayers()){
            // If we looking for specified owner
	    if (player != p) {
		continue;
	    }
            
            for (Entity e : player.entities) { 
                if (e.isDead() || !(e instanceof EntityActor) /*|| (!e.owner.isEnemyFor(this))*/) {
                    continue;
                }

                EntityActor a = (EntityActor) e;
if(a.boundingBox.getX() == 0) continue;
                // r is a radius in pixels; compare squared with squared. This
                // compared the squared distance with r itself, so a 5-cell
                // weapon only saw enemies within ~10 px, and turrets and idle
                // units almost never acquired targets.
                if (a.getPosition().distanceToSq(center) < r * r) {
                    closest.add(a);
                }
            }
        }

	return closest;
    }

    public void spawn() {
	EntityMcv mcv = new EntityMcv(spawn);
	mcv.isVisible = true;
        mcv.owner = this;
        entities.add(mcv);
	this.world.spawnEntityInWorld(mcv);

	EntityHeavyTank eht = new EntityHeavyTank(new Pos(this.spawn.getCellX() + 3, this.spawn.getCellY() + 3));
	eht.isVisible = true;
        //entities.add(eht);
	//this.world.spawnEntityInWorld(eht);

	int n = World.getRandomInt(15, 50);

	for (int i = 0; i < n; i++) {
	    int rx = this.spawn.getCellX() + World.getRandomInt(-10, 10);
	    int ry = this.spawn.getCellY() + World.getRandomInt(-10, 10);

	    Pos randomPoint = new Pos(rx, ry);

	    if (!world.isCellPassable(randomPoint)) {
		continue;
	    }
	    
	    EntityInfantry e = null;
	    switch (World.getRandomInt(0, 3)) {
                case 0:
                    e = new EntityRifleTrooper(randomPoint, world.blockingEntityMap.getFreeSubCell(randomPoint, SubCell.CENTER));
                    break;

                case 1:
                    e = new EntityRocketTrooper(randomPoint, world.blockingEntityMap.getFreeSubCell(randomPoint, SubCell.CENTER));
                    break;

                case 2:
                    e = new EntityGrenadeTrooper(randomPoint, world.blockingEntityMap.getFreeSubCell(randomPoint, SubCell.CENTER));
                    break;
	    }
	    
	    e.currentFacing = World.getRandomInt(0, EntityInfantry.MAX_FACING);
            //entities.add(e);
	    e.isVisible = true; 
            //this.world.spawnEntityInWorld(e);
	}

	//Player other = new Player(world, "", Alignment.SOVIET, new Color(0, 200, 0));
	/*EntityMammothTank eht = new EntityMammothTank(24.0f * this.spawnX + 12 * 24, 24.0f * this.spawnY + 7 * 24, team, this);
	eht.isVisible = true;
	this.world.spawnEntityInWorld(eht);

	EntityMammothTank eht2 = new EntityMammothTank(24.0f * this.spawnX + 14 * 24, 24.0f * this.spawnY + 7 * 24, team, this);
	eht.isVisible = true;
	this.world.spawnEntityInWorld(eht2);
	
	EntityMammothTank emt3 = new EntityMammothTank(24.0f * this.spawnX + 13 * 24, 24.0f * this.spawnY + 6 * 24, team, this);
	eht.isVisible = true;
	this.world.spawnEntityInWorld(emt3);	
		*/
	/*EntityConstructionYard m = new EntityConstructionYard(24.0f * this.spawnX, 24.0f * this.spawnY, team, other);
	m.isVisible = true;
	*/
	/*EntityFireTurret eft = new EntityFireTurret(24.0f * this.spawnX + 24 * 10, 24.0f * this.spawnY + 24 * 5, team, other);
	eft.isVisible = true;
	//this.world.spawnEntityInWorld(eft);
	
	EntityTeslaCoil etc = new EntityTeslaCoil(24.0f * this.spawnX + 24 * 10, 24.0f * this.spawnY + 24 * 4, team, other);
	etc.isVisible = true;
	this.world.spawnEntityInWorld(etc);	*/
/*
	this.world.spawnEntityInWorld(m);	
	*/
	this.base.gainCash(1000);
    }

    public OrderTargeter getBestOrderTargeterForTarget(Target target) {
	if (this.selectedEntities.isEmpty()) {
	    return null;
	}

	OrderTargeter bestTargeter = null;
	for (Entity e : this.selectedEntities) {
	    if (!(e instanceof EntityActor) || e.isDead() || !e.isSelected || e.owner != this) {
		continue;
	    }

	    EntityActor actor = (EntityActor) e;

	    for (OrderTargeter ot : actor.getOrders()) {
		if (bestTargeter == null || (ot.canTarget(e, target) && ot.priority > bestTargeter.priority)) {
		    bestTargeter = ot;
		}
	    }
	}

	return bestTargeter;
    }

    public void selectOneEntity(Entity e) {
	this.selectedEntities.clear();

	if (e instanceof EntityActor && !e.isDead() && e.isVisible) {
	    e.isSelected = true;
	    this.selectedEntities.addFirst(e);

	    if (e instanceof INotifySelected) {
		((INotifySelected) e).notifySelected();
	    }

	    if (e.owner == this) { 
		((EntityActor) e).playSelectedSound();
	    }
	}
    }    

    public boolean isAnyActorEntitySelected() {
	boolean isAnySelected = false;

	for (Entity e : this.selectedEntities) {
	    if (!e.isSelected && (e instanceof EntityActor && !e.isDead() && e.isVisible)) {
		isAnySelected = true;
	    }
	}

	return isAnySelected;
    }

    public void removeNotActuallySelectedEntities() {
	LinkedList<Entity> list = new LinkedList<>();
	for (Entity e : this.selectedEntities) {
	    if (e.isSelected && !e.isDead() && e.isVisible) {
		list.add(e);
	    }
	}

	this.selectedEntities = list;
    }

    public Team getTeam() {
	return this.team;
    }
    
    public void update() {
	this.base.update();
    }

    public void notifyDamaged(Entity entity, EntityActor firedBy, int amount,
	    Warhead warhead) {

    }

    public boolean isEnemyFor(Player player) {
	return this.team != player.team;
    }
}
