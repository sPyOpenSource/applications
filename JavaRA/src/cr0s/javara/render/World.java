package cr0s.javara.render;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.Random;

import cr0s.javara.combat.TargetType;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.IShroudRevealer;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.building.BibType;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.building.EntityBuildingProgress;
import cr0s.javara.entity.effect.Explosion;
import cr0s.javara.entity.effect.SequencePlayer;
import cr0s.javara.entity.effect.Smoke;
import cr0s.javara.entity.turreted.IHaveTurret;

import cr0s.javara.gameplay.Player;
import cr0s.javara.order.ITargetLines;
import cr0s.javara.order.TargetLine;
import cr0s.javara.perfomance.Profiler;
import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.render.EntityBlockingMap.Influence;
import cr0s.javara.render.map.InfantryPathfinder;
import cr0s.javara.render.map.SmudgeLayer;
import cr0s.javara.render.map.TileMap;
import cr0s.javara.render.map.TileSet;
import cr0s.javara.render.map.VehiclePathfinder;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.CellChooser;
import cr0s.javara.util.Log;
import cr0s.javara.util.Pos;
import cr0s.javara.util.SpriteSheet;

import javafx.scene.Scene;
import javafx.scene.layout.BorderPane;
import javafx.scene.shape.Rectangle;
import javafx.animation.AnimationTimer;
import javafx.scene.layout.StackPane;

public class World extends AnimationTimer {
    private static final Log LOG = Log.of(World.class);

    private final TileMap map;
    private final VehiclePathfinder vp;
    private final InfantryPathfinder ip;
    private final ArrayList<Player> players = new ArrayList<>();
    private final int PASSES_COUNT = 3;

    public EntityBlockingMap blockingEntityMap;
    public final int MAX_RANGE = 50;
    public BorderPane root;

    boolean canRender = true;

    /**
     * Short-lived visual entities (explosions, smoke, muzzle flashes, tesla zaps,
     * ...) that are not owned by any player. They are ticked every frame and
     * removed - together with their scene-graph nodes - as soon as they finish,
     * so they cannot leak and make the game slower the longer it runs.
     */
    private final ArrayList<Entity> effects = new ArrayList<>();

    private int removeDeadTicks = 0;
    private final int REMOVE_DEAD_INTERVAL_TICKS = 20;
    public static Random random = new Random(System.currentTimeMillis());
    private final ArrayList<Pos> pointsInRange[] = new ArrayList[MAX_RANGE + 1];

    public World(String mapName) {
	map = new TileMap(mapName);

	map.smudges = new SmudgeLayer(map);
	//this.blockingMap = new int[map.getWidth()][map.getHeight()];
	this.blockingEntityMap = new EntityBlockingMap(this);

	map.fillBlockingMap(EntityBlockingMap.blockingMap);

	this.vp = new VehiclePathfinder(this);
	this.ip = new InfantryPathfinder(this);

	generateRangePoints();
    }

    private void generateRangePoints() {
	for (int i = 0; i < MAX_RANGE + 1; i++) {
	    pointsInRange[i] = new ArrayList<>();
	}

	for (int j = -MAX_RANGE; j <= MAX_RANGE; j++) {
	    for (int i = -MAX_RANGE; i <= MAX_RANGE; i++) {
		if (MAX_RANGE * MAX_RANGE >= i * i + j * j) {
		    pointsInRange[(int)Math.ceil(Math.sqrt(i * i + j * j))].add(new Pos(i, j));
		}
	    }
	}
    }

    @Override
    public void handle(long delta) {
	Profiler.getInstance().startForSection("World tick");
	
	Profiler.getInstance().startForSection("World: shroud tick");
	/*if (GUI.getInstance().getPlayer().getShroud() != null) {
	    GUI.getInstance().getPlayer().getShroud().getRenderer().update(GUI.getInstance().getPlayer().getShroud());
	} else {
	    GUI.getInstance().getObserverShroudRenderer().update(null);
	}*/
	Profiler.getInstance().stopForSection("World: shroud tick");

	if (removeDeadTicks++ > REMOVE_DEAD_INTERVAL_TICKS) {
	    removeDeadTicks = 0;
	    for (Player player : players) {
		ConcurrentLinkedQueue<Entity> list = new ConcurrentLinkedQueue<>();
		for (Entity e : player.entities) {
		    if (!e.isDead()) {
			list.add(e);
		    } else {
			// Remove render children from scene graph
			e.detachFromScene(root);
		    }
		}
		player.entities = list;
	    }
	}
	
	this.blockingEntityMap.update();
	// update() clears every building's cells. Mark them all again before any
	// unit moves: re-marking each building on its own turn in the loop
	// below left the later players' buildings unmarked while the earlier
	// players' units planned paths, so those units walked through them.
	// Units too: weapons find their victims through this map, so a shot
	// processed before the target's own turn found no one there. The first
	// player's Tesla zaps and other hits did no damage to later players.
	for (Player player : players) {
	    for (Entity e : player.entities) {
		if (e.isDead()) {
		    continue;
		}
		if (e instanceof EntityBuilding eb) {
		    this.blockingEntityMap.occupyForBuilding(eb);
		} else if (e instanceof MobileEntity me) {
		    this.blockingEntityMap.occupyForMobileEntity(me);
		}
	    }
	}
	
	// Update all entities
	Profiler.getInstance().startForSection("World: entity tick");

        for(Player player : players) {
            for (Entity e : player.entities) {
                if (!e.isDead()) { 
                    // Reveal shroud
                    if (e instanceof IShroudRevealer) {
                        /*if (e.owner.getShroud() != null) {
                            e.owner.getShroud().exploreRange((int) e.boundingBox.getCenterX() / 24, (int) e.boundingBox.getCenterY() / 24, ((IShroudRevealer) e).getRevealingRange());
                        }*/
                    }

                    if (e instanceof IHaveTurret iHaveTurret) {
                        iHaveTurret.updateTurrets(delta);
                    }

                    // For mobile entities, after entity updated, update it's blocking map state to avoid entity movement collisions
                    if (e instanceof MobileEntity mobileEntity) {
                        // Free previous blocking map state before entity moves
                        this.blockingEntityMap.freeForMobileEntity(mobileEntity);

                        e.updateEntity(delta);

                        // Lock next entity position. Or re-lock current, if position is not changed
                        this.blockingEntityMap.occupyForMobileEntity(mobileEntity);
                    } else {
                        e.updateEntity(delta);
                    }

                    if (e instanceof ITargetLines && e.isSelected) {
                        for (TargetLine tl : ((ITargetLines) e).getTargetLines()) {
                            tl.update(delta);
                        }
                    }
                }
            }
        }
	Profiler.getInstance().stopForSection("World: entity tick");
	
	// Tick short-lived visual effects and remove the finished ones so their
	// scene-graph nodes are released instead of leaking for the whole session.
	Profiler.getInstance().startForSection("World: effects tick");
	Iterator<Entity> effectIt = this.effects.iterator();
	while (effectIt.hasNext()) {
	    Entity e = effectIt.next();
	    if (e.isDead()) {
		e.detachFromScene(root);
		effectIt.remove();
	    } else {
		e.updateEntity(delta);
	    }
	}
	Profiler.getInstance().stopForSection("World: effects tick");
	
	updatePlayers();
	checkVictory();
	
	Profiler.getInstance().stopForSection("World tick");
    }

    // ---- Victory condition ----

    /** Ticks between victory checks (about once a second). */
    public static final int VICTORY_CHECK_INTERVAL = 60;
    private int victoryCheckTicks;
    private boolean gameOver;
    private Player winner;
    
    /** Players that have had something on the map; only they can be defeated. */
    private final java.util.Set<Player> playersInGame = new java.util.HashSet<>();
    private final java.util.Set<Player> defeatedPlayers = new java.util.HashSet<>();
    
    /** Called once, on the FX thread, when the game ends (winner is null for a draw). */
    public java.util.function.Consumer<Player> onGameOver;

    /**
     * A player is out once they have no buildings (walls don't count) and no
     * units left.
     * @param p
     * @return 
     */
    public static boolean hasNothingLeft(Player p) {
	for (Entity e : p.entities) {
	    if (e.isDead()) {
		continue;
	    }
	    if (e instanceof EntityBuilding && !(e instanceof cr0s.javara.entity.building.common.EntityWall)) {
		return false;
	    }
	    if (e instanceof MobileEntity) {
		return false;
	    }
	}
	return true;
    }

    /**
     * Ends the game when no two players left standing are enemies: the last
     * side standing wins.
     */
    public void checkVictory() {
	if (this.gameOver || this.players.size() < 2 || ++this.victoryCheckTicks < VICTORY_CHECK_INTERVAL) {
	    return;
	}
	this.victoryCheckTicks = 0;

	ArrayList<Player> standing = new ArrayList<>();
	for (Player p : this.players) {
	    if (!hasNothingLeft(p)) {
		this.playersInGame.add(p);
		standing.add(p);
	    } else if (this.playersInGame.contains(p) && this.defeatedPlayers.add(p)) {
		LOG.info(p.name + " has been defeated");
	    }
	}
	if (this.playersInGame.size() < 2) {
	    return; // not everyone has started yet
	}
	for (Player a : standing) {
	    for (Player b : standing) {
		if (a != b && a.isEnemyFor(b)) {
		    return; // still a fight on
		}
	    }
	}

	this.gameOver = true;
	this.winner = standing.isEmpty() ? null : standing.get(0);
	LOG.info(this.winner == null ? "Game over: no one is left" : "Game over: " + this.winner.name + " wins");
	this.stop();
	if (this.onGameOver != null) {
	    Player w = this.winner;
	    Runnable show = () -> this.onGameOver.accept(w);
	    if (javafx.application.Platform.isFxApplicationThread()) {
		show.run();
	    } else {
		javafx.application.Platform.runLater(show);
	    }
	}
    }

    public boolean isGameOver() {
	return this.gameOver;
    }

    /** The player whose side won, or null (still playing, or a draw).
     * @return  */
    public Player getWinner() {
	return this.winner;
    }

    public boolean isDefeated(Player p) {
	return this.defeatedPlayers.contains(p);
    }

    /**
     * Renders all world's graphics.
     * @return 
     */
    public BorderPane render() {
        Profiler.getInstance().startForSection("r: Map");
        root = map.getPane();
        Profiler.getInstance().stopForSection("r: Map");
	
	Profiler.getInstance().startForSection("r: Entity");
	// Render bibs
	/*for (Entity e : this.entities) {		    
	    if (!e.isDead() && e.isVisible) { 
		//if (e instanceof EntityBuilding) {
		    //renderEntityBib((EntityBuilding) e);
                    //mapBounds.getChildren().add(e.renderEntity());
		//}
	    }
	}

	// Make rendering passes
	for (int i = -2; i < PASSES_COUNT; i++) {
	    for (Entity e : this.entities) {		    
		if (!e.isDead() && e.isVisible && e.shouldRenderedInPass(i)) { 
		    //e.renderEntity(g);
                    //mapBounds.getChildren().add(e.renderEntity());
		    if (e instanceof ITargetLines && e.isSelected) {
			for (TargetLine tl : ((ITargetLines) e).getTargetLines()) {
			    //tl.render(g);
			}
		    }
		}
	    }
	}	

	//map.renderMapEntities(container, g, camera);

	// Debug: render blocked cells
	if (GUI.DEBUG_MODE) {
	    Color blockedColor = Color.rgb(64, 0, 0, 64f/255);
		
	    for (int y = (int) (-GUI.getInstance().getCamera().getTranslateY()) / 24; y < map.getHeight(); y++) {
		for (int x = (int) (-GUI.getInstance().getCamera().getTranslateX()) / 24; x < map.getWidth(); x++) {
		    if (!this.isCellPassable(new Pos(x, y))) {
			g.setColor(blockedColor);
			g.fillRect(x * 24, y * 24, 24, 24);
			g.setColor(pColor);
		    }		
		}
	    }
	}*/	

	//renderSelectionBoxes(g);
	
	Profiler.getInstance().stopForSection("r: Entity");

	Profiler.getInstance().startForSection("r: Shroud");
	/*if (GUI.getInstance().getPlayer().getShroud() != null) {
	    GUI.getInstance().getPlayer().getShroud().getRenderer().renderShrouds(g);
	} else {
	    GUI.getInstance().getObserverShroudRenderer().renderShrouds(g);
	}
	Profiler.getInstance().stopForSection("r: Shroud");
	
	GUI.getInstance().getBuildingOverlay().render(g);*/
        return root;
    }

    /**
     * Renders building foundation (bib).
     * @param b building
     */
    private void renderEntityBib(final EntityBuilding b) {
	BibType bt = b.getBibType();

	SpriteSheet bibSheet = ResourceManager.getInstance().getBibSheet(bt);
	if (bt == BibType.NONE || bibSheet == null) {
	    return;
	}

	//bibSheet.startUse();
	int x = (int) b.boundingBox.getX(), y = (int) b.boundingBox.getY();
	int bibCount;

	switch (bt) { 
            case SMALL:
                bibCount = 2;
                break;

            case MIDDLE:
                bibCount = 3;
                break;

            case BIG:
                bibCount = 4;
                break;

            default:
                //bibSheet.endUse();
                return;
	}

	if (bibCount > 1) {
	    for (int bibY = 0; bibY < 2; bibY++) {
		for (int bibX = 0; bibX < bibCount; bibX++) {
		    int index = bibCount * bibY + bibX;	

		    //bibSheet.getSubImage(0, index).drawEmbedded(x + 24 * bibX,  y + 24 * (b.getHeightInTiles() / 2) + 24 * bibY - 12, 24, 24);
		}
	    }
	}

	//bibSheet.endUse();
    }

    private void renderSelectionBoxes(Scene g) {
	/*for (Entity e : this.entities) {
	    if (!e.isDead() && e.isVisible) {
		if ((e instanceof ISelectable) && (e.isSelected)) { 
		    e.drawSelectionBox(g);
		} else if (e.isMouseOver) {
		    e.drawHpBar(g);
		}
	    }
	}*/		    
    }

    public TileMap getMap() {
	return map;
    }

    /**
     * Adds this entity's render children to the scene graph (exactly as before,
     * preserving absolute positioning) and remembers the parent node on the
     * entity so that {@link Entity#setDead()} can remove those children again.
     * Entities that are never removed from the scene graph leak memory and make
     * the game slower the longer it runs.
     * @param e
     */
    public void spawnEntityInWorld(Entity e) {
        LOG.debug("Spawned entity " + e.getClass().getSimpleName());
        try {
            StackPane node = e.renderEntity();
            if (node != null && root != null) {
                e.attachToScene(root, node);
            }
        } catch (Exception ex) {}
    }

    /**
     * Spawns a short-lived visual effect (explosion, smoke, muzzle flash, tesla
     * zap, ...) that is not owned by any player. The effect is ticked every
     * frame and removed - together with its scene-graph node - as soon as it
     * finishes, so it cannot leak for the rest of the session.
     * @param e
     */
    /** Visual effects still playing (read-only view, for tests). */
    public java.util.List<Entity> getEffects() {
        return java.util.Collections.unmodifiableList(this.effects);
    }

    public void registerEffect(Entity e) {
        spawnEntityInWorld(e);
        this.effects.add(e);
    }

    /**
     * 
     * @param boundingBox
     * @return list of entities selected
     */
    public ConcurrentLinkedQueue<Entity> selectMovableEntitiesInsideBox(Rectangle boundingBox) {
	ConcurrentLinkedQueue<Entity> selectedEntities = new ConcurrentLinkedQueue<>();

	/*for (Entity e : this.entities) {
	    if (!e.isDead() && (e instanceof ISelectable) && (e instanceof MobileEntity)) {
		if (boundingBox.intersects(e.boundingBox.getBoundsInLocal())) { 
		    ((ISelectable) e).select();

		    selectedEntities.add(e);
		} else {
		    ((ISelectable) e).cancelSelect();
		}
	    }
	}*/

	return selectedEntities;
    }

    public void cancelAllSelection() {
	//GUI.getInstance().getPlayer().selectedEntities.clear();

	/*for (Entity e : this.entities) {
	    if (e instanceof ISelectable) {
		((ISelectable) e).cancelSelect();
	    }
	}*/	    
    }

    /**
     * Returns entity in point. This can building entity or vehicle, infantry.
     * @param x point X
     * @param y point Y
     * @return Entity, if found or null, if not
     */
    public Entity getEntityInPoint(double x, double y) {
	return getEntityInPoint(x, y, false);
    }

    /**
     * Returns only non-building entity, located in point.
     * @param x point X
     * @param y point Y
     * @return Entity or null
     */
    public Entity getEntityNonBuildingInPoint(float x, float y) {
	return getEntityInPoint(x, y, true);
    }

    private Entity getEntityInPoint(double x, double y, boolean onlyNonBuildings) {
	// First check non-buildings entities
	/*for (Entity e : this.entities) {
	    if (!e.isDead() && e instanceof ISelectable && !(e instanceof EntityBuilding)) {
		if (e.boundingBox.contains(x, y)) {
		    return e;
		}
	    }
	}

	// Check buildings
	if (!onlyNonBuildings) {
	    for (Entity e : this.entities) {
		if (!e.isDead() && e instanceof ISelectable && (e instanceof EntityBuilding)) {
		    if (e.boundingBox.contains(x, y)) {
			return e;
		    }
		}
	    }
	}*/

	return null;
    }

    private void updatePlayers() {
	for (Player p : this.players) {
	    p.update();
	}
    }

    public EntityBuilding addBuildingTo(EntityBuilding b) {
	EntityBuildingProgress ebp = new EntityBuildingProgress(b);

	ebp.isVisible = true;

	this.spawnEntityInWorld(ebp);
        return ebp;
    }

    public boolean isCellPassable(Pos x) {
	return isCellPassable(x, SubCell.FULL_CELL);
    }
    
    public boolean isCellPassable(Pos x, SubCell sub) {
	/*if (x.getCellX() >= this.map.getWidth() || x.getCellY() >= this.map.getHeight()) {
	    return false;
	}

	if (x.getCellX() < 0 || x.getCellY() < 0) {
	    return false;
	}*/

	if (!this.map.isInMap(x.getX(), x.getY())) {
	    return false;
	}

	// Ground units cannot walk through water, river or rocks
	int surfaceId = this.map.getSurfaceIdAt(x);
	if (surfaceId == TileSet.SURFACE_WATER_ID
	    || surfaceId == TileSet.SURFACE_RIVER_ID
	    || surfaceId == TileSet.SURFACE_ROCK_ID) {
	    return false;
	}

	return (this.blockingEntityMap.isSubcellFree(x, sub)) && (
                   blockingEntityMap.getCellInfluences(x) == 0 
		|| blockingEntityMap.getCellInfluences(x) == TileSet.SURFACE_CLEAR_ID
		|| blockingEntityMap.getCellInfluences(x) == TileSet.SURFACE_BUILDING_CLEAR_ID
		|| blockingEntityMap.getCellInfluences(x) == TileSet.SURFACE_BEACH_ID
		|| blockingEntityMap.getCellInfluences(x) == TileSet.SURFACE_ROAD_ID
		|| blockingEntityMap.getCellInfluences(x) == TileSet.SURFACE_ROUGH_ID);
    }

    public boolean isCellBuildable(Pos x) {
	return isCellBuildable(x, false);
    }

    public boolean isCellBuildable(Pos x, boolean isMcvDeploy) {
	if (!this.map.isInMap(x.getX(), x.getY())) {
	    return false;
	}

	// Ground buildings cannot be placed on water, river or rocks
	int surfaceId = this.map.getSurfaceIdAt(x);
	if (surfaceId == TileSet.SURFACE_WATER_ID
	    || surfaceId == TileSet.SURFACE_RIVER_ID
	    || surfaceId == TileSet.SURFACE_ROCK_ID) {
	    return false;
	}

	int cx = x.getCellX();
	int cy = x.getCellY();

	// Check if cell is occupied by a building or unit (blockingMap == -1)
	if (!isMcvDeploy && cx >= 0 && cx < EntityBlockingMap.blockingMap.length
	    && cy >= 0 && cy < EntityBlockingMap.blockingMap[0].length
	    && EntityBlockingMap.blockingMap[cx][cy] == -1) {
	    return false;
	}

	return (isMcvDeploy || !this.blockingEntityMap.isAnyInfluenceInCell(x)) && (this.map.getResourcesLayer().isCellEmpty(x));
    }

    public boolean blocked(PathFindingContext arg0, int x, int y) {
	return !((MobileEntity) arg0.getMover()).canEnterCell(new Pos(x, y));
    }

    // TODO: add lower costs to roads and higher to beaches, roughs
    public float getCost(PathFindingContext ctx, int x, int y) {
	return 1;
    }

    public int getHeightInTiles() {
	return this.map.getHeight();
    }

    public int getWidthInTiles() {
	return this.map.getWidth();
    }

    public VehiclePathfinder getVehiclePathfinder() {
	return this.vp;
    }
    
    public InfantryPathfinder getInfantryPathfinder() {
	return this.ip;
    }

    public void occupyRandomSpawnForPlayer(Player p) {
	ArrayList<Pos> spawns = this.map.getSpawnPoints();

	if (!spawns.isEmpty()) {
	    int randomSpawnIndex = random.nextInt(spawns.size());
	    Pos spawnPoint = spawns.get(randomSpawnIndex);

	    spawns.remove(randomSpawnIndex);

	    p.setSpawn(spawnPoint);
	}
    }

    public void addPlayer(Player p) {
	this.players.add(p);

	occupyRandomSpawnForPlayer(p);
	p.spawn();
    }

    public boolean isPossibleToBuildHere(int x, int y, EntityBuilding eb) {
	int[][] blockingCells = eb.getBlockingCells();

	for (int bX = 0; bX < eb.getWidthInTiles(); bX++) {
	    for (int bY = 0; bY < eb.getHeight(); bY++) {
		if (blockingCells[bX][bY] != TileSet.SURFACE_BUILDING_CLEAR_ID && !isCellBuildable(new Pos(x + bX, y + bY))) {
		    return false;
		}
	    }
	}

	return true;
    }

    public ConcurrentLinkedQueue<Entity> getEntitiesList() {
	ConcurrentLinkedQueue<Entity> all = new ConcurrentLinkedQueue<>();
	for (Player p : this.players) {
	    all.addAll(p.entities);
	}
	return all;
    }

    public EntityBuilding getBuildingInCell(Pos cellPos) {
	/*ConcurrentLinkedQueue<Influence> cellInf = this.blockingEntityMap.getCellInfluences(cellPos);

	if (cellInf == null) {
	    return null;
	}
	
	for (Influence i : cellInf) {
	    if (i.entity instanceof EntityBuilding entityBuilding) {
		return entityBuilding;
	    }
	}*/

	return null;
    }

    public MobileEntity getMobileEntityInCell(Pos cellPos) {
	/*ConcurrentLinkedQueue<Influence> cellInf = this.blockingEntityMap.getCellInfluences(cellPos);
	
	if (cellInf == null) {
	    return null;
	}
	
	for (Influence i : cellInf) {
	    if (i.entity instanceof MobileEntity mobileEntity) {
		return mobileEntity;
	    }
	}*/

	return null;
    }

    public boolean isCellBlockedByEntity(Pos cellPos) {
	return !this.blockingEntityMap.isSubcellFree(cellPos, SubCell.FULL_CELL);
    }
    
    public boolean isCellBlockedByEntity(Pos cellPos, SubCell sub) {
	return !this.blockingEntityMap.isSubcellFree(cellPos, sub);
    }    

    public static int getRandomInt(int from, int to) {
	return from + random.nextInt(to - from);
    }

    public ArrayList<Pos> chooseTilesInAnnulus(Pos centerPos, int minRange, int maxRange, CellChooser chooser) {
	ArrayList<Pos> res = new ArrayList<>();

	if (minRange > maxRange) {
	    throw new IllegalArgumentException("minRange > maxRange");
	}
	
	if (maxRange > this.pointsInRange.length) {
	    throw new IllegalArgumentException("maxRange exceeds possible value: " + this.pointsInRange.length);
	}
	
	for (int i = minRange; i <= maxRange; i++) {
	    for (Pos p : this.pointsInRange[i]) {
		int cellPosX = centerPos.getCellX() + p.getCellX();
		int cellPosY = centerPos.getCellY() + p.getCellY();

		Pos cellPoint = new Pos(cellPosX, cellPosY);

		if (map.isInMap(cellPosX * 24, cellPosY * 24) && chooser.isCellChoosable(cellPoint)) {
		    res.add(cellPoint);
		}
	    }
	}

	return res;
    }    
    
    public ArrayList<Pos> chooseTilesInCircle(Pos centerPos, int range, CellChooser chooser) {
	ArrayList<Pos> res = new ArrayList<>();

	for (int i = 0; i <= range; i++) {
	    for (Pos p : this.pointsInRange[i]) {
		double cellPosX = centerPos.getX() + p.getX();
		double cellPosY = centerPos.getY() + p.getY();

		Pos cellPoint = new Pos(cellPosX, cellPosY);

		if (map.isInMap(cellPosX, cellPosY) && chooser.isCellChoosable(cellPoint)) {
		    res.add(cellPoint);
		}
	    }
	}

	return res;
    }

    public ArrayList<Pos> choosePassableCellsInCircle(Pos centerPos, int range) {
	return this.chooseTilesInCircle(centerPos, range, new CellChooser() {

	    @Override
	    public boolean isCellChoosable(Pos cellPos) {
		return isCellPassable(cellPos);
	    }

	});
    }

    public TargetType getCellTargetType(Pos cellPos) {
	int x = (int) cellPos.getX();
	int y = (int) cellPos.getY();
	
	if (!this.map.isInMap(x, y)) {
	    return null;
	}
	
	if (EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_BEACH_ID 
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_BUILDING 
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_BUILDING_CLEAR_ID 
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_CLEAR_ID
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_ORE_GEM
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_ORE_GOLD
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_ROAD_ID
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_ROCK_ID
		|| EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_ROUGH_ID) {
	    return TargetType.GROUND;
	} else {
	    if (EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_RIVER_ID
		    || EntityBlockingMap.blockingMap[x][y] == TileSet.SURFACE_WATER_ID) {
		return TargetType.WATER;
	    }
	}
	
	return TargetType.AIR;
    }

    public void spawnExplosionAt(Pos pos, String explosionType) {
	Explosion e = new Explosion(pos, explosionType);
	e.isVisible = true;
	
	this.registerEffect(e);
    }

    public void spawnSmokeAt(Pos pos, String smokeSprite) {
	Smoke s = new Smoke(pos, smokeSprite);
	s.isVisible = true;
	
	this.registerEffect(s);	
    }

    public ArrayList<Pos> chooseTilesInCircle(Pos targetTile, int i) {
	return this.chooseTilesInCircle(targetTile, i, new CellChooser() {
	    @Override
	    public boolean isCellChoosable(Pos cellPos) {
		return true;
	    }    
	});
    }

    public ArrayList<EntityActor> getActorsInCircle(final Pos pos, float range) {
	ArrayList<EntityActor> result = new ArrayList<>();
	ArrayList<Pos> tiles = this.chooseTilesInCircle(pos.Clone(), (int) Math.floor(range / 24.0f));
	
	for (Pos tile : tiles) {
	    ConcurrentLinkedQueue<Influence> influences = this.blockingEntityMap.getEntityInfluences(tile);
	    
	    if (influences == null) {
		continue;
	    }
	    
	    for (Influence cellInf : influences) {
		if (cellInf.entity != null && (cellInf.entity instanceof EntityActor)) {
		    // XXX: additional check for duplicates increases algorithm complexity
		    // TODO: look for another ways to avoid duplicates for actors, that occupies more than one cell 
		    if (!result.contains((EntityActor) cellInf.entity)) {
			result.add((EntityActor) cellInf.entity);
		    }
		}
	    }
	}
	
	return result;
    }

    public static float getRandomFloat(float from, float to) {
	return from + (random.nextFloat() % (to - from));
    }
    
    public Pos chooseClosestPassableCellInRangeAroundOtherCell(Pos myCellPos, Pos destCell, float destRange) {
	// Find free cells in range, starting from closest range
	ArrayList<Pos> cells = new ArrayList<>();
	for (int range = 1; range <= destRange; range++) {
	    cells.addAll(choosePassableCellsInCircle(destCell, range));
	}

	// Select closest to us and within range
	Pos closest = (!cells.isEmpty()) ? cells.get(0) : null;
	float minDistance = 0;
	for (Pos pos : cells) {
	    float distance = (float) pos.distanceTo(myCellPos);
	    if (pos.distanceTo(destCell) >= destRange) { // not within range, ignore
		continue;
	    }
	    
	    if (minDistance == 0 || distance < minDistance) {
		closest = pos;
		minDistance = distance;
	    }
	}

	return closest;	
    }

    public void playSequenceAt(Sequence deathSequence, Pos position) {
	SequencePlayer sp = new SequencePlayer(position, deathSequence);
	sp.isVisible = true;
	
	this.registerEffect(sp);
    }

    public ArrayList<Pos> chooseTilesInAnnulus(Pos center, int minRange,
	    int maxRange) {
	// Choose any tiles in annulus
	return this.chooseTilesInAnnulus(center, minRange, maxRange, new CellChooser() {
	    @Override
	    public boolean isCellChoosable(Pos cellPos) {
		return true;
	    }    
	});
    }

    public ArrayList<Player> getPlayers() {
	return this.players;
    }
}
