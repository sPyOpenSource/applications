package cr0s.javara.ai;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;

import cr0s.javara.ai.Squad.SquadType;
import cr0s.javara.ai.states.ExplorationState;
import cr0s.javara.ai.states.GroundCombatState;
import cr0s.javara.ai.states.GroundDefendState;
import cr0s.javara.combat.Armament;
import cr0s.javara.entity.building.Defensive;
import cr0s.javara.entity.building.common.EntityProc;
import cr0s.javara.entity.building.common.EntityWall;
import cr0s.javara.combat.Warhead;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.actor.activity.Activity;
import cr0s.javara.entity.actor.activity.activities.Wait;
import cr0s.javara.entity.actor.activity.activities.harvester.FindResources;
import cr0s.javara.entity.building.BuildingType;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.building.EntityBuildingProgress;
import cr0s.javara.entity.building.common.EntityConstructionYard;
import cr0s.javara.entity.infantry.china.EntityHacker;
import cr0s.javara.entity.vehicle.common.EntityHarvester;
import cr0s.javara.entity.vehicle.common.EntityMcv;

import cr0s.javara.gameplay.Player;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.main.GUI;
import cr0s.javara.order.Order;
import cr0s.javara.perfomance.Profiler;
import cr0s.javara.render.World;
import cr0s.javara.resources.ResourceManager;
import cr0s.javara.util.CellChooser;
import cr0s.javara.util.Log;
import cr0s.javara.util.Pos;

import org.yaml.snakeyaml.Yaml;
import javafx.scene.paint.Color;

public class AIPlayer extends Player {
    private static final Log LOG = Log.of(AIPlayer.class);

    private class Enemy {
	public float aggro;

	public Enemy(float aggro) {
	    this.aggro = aggro;
	}
    }

    private boolean enabled;
    private int ticks;
    private final int feedbackTime = 30;
    public int squadSize = 16;
    /** Stop adding optional buildings at this many (power and refineries still get built when needed). */
    public int maxBuildings = 30;
    /** Most defensive structures to keep. */
    public int maxDefenses = 10;

    public int retreatHealthPercent = 50;
    public int retreatCasualtyPercent = 40;
    public int reengageHealthPercent = 80;
    public int minAttackSquadSize = 4;
    public int recoverTimeoutTicks = 1800;
    public int baseRegenInterval = 30;
    public int baseRegenHp = 10;
    public int baseRegenRadius = 20;

    public int defenseMinRadius = 5;
    public int defenseMaxRadius = 20;
    public int defenseMinSpacing = 3;
    public int defenseOverlapTarget = 2;
    public int defenseThreatRadius = 35;

    private ArrayList<Squad> squads = new ArrayList<>();
    private Squad explorationSquad;
    ArrayList<EntityActor> unitsHangingAroundTheBase = new ArrayList<>();
    private ArrayList<EntityActor> activeUnits = new ArrayList<>();

    public ArrayList<EntityActor> getUnitsHangingAroundTheBase() {
	return this.unitsHangingAroundTheBase;
    }

    private final int assignRolesInterval = 20;
    private final int rushInterval = 600;
    private final int attackForceInterval = 30;

    public int structureProductionInactiveDelay = 125;
    public int structureProductionActiveDelay = 10;
    public int minimumDefenseRadius = 5;
    public int maximumDefenseRadius = 20;

    public int newProductionCashThreshold = 5000;
    public int idleBaseUnitsMaximum = 12;

    /** Hackers kept at home to earn money; any beyond this fight as usual. */
    public static final int MAX_HOME_HACKERS = 6;
    private final ArrayList<EntityHacker> homeHackers = new ArrayList<>();
    public int rushAttackScanRadius = 15;
    public int protectUnitScanRadius = 15;

    public int maxBaseRadius = 20;

    /** Harvesters wanted per refinery; the refinery itself comes with one. */
    public int harvestersPerRefinery = 2;
    /** Never build more harvesters than this. */
    public int maxHarvesters = 8;
    /** Stop building aircraft at this many; Dragons are cheap and would crowd out everything else. */
    public int maxAirUnits = 12;
    public boolean shoudlRepairBuildings = true;

    // Tables
    HashMap<String, Float> unitsToBuild;
    HashMap<String, Float> buildingFractions;
    HashMap<String, String[]> unitCommonNames;
    HashMap<String, String[]> buildingCommonNames;
    HashMap<String, Integer> buildingLimits;

    private Pos defenseCenter;
    private final BaseBuilder bb;
    private final DefensePlanner defensePlanner;
    private final HashMap<Player, Enemy> aggro = new HashMap<>();

    /** Enemies closer than this (in cells) to the spawn count as an attack on the base. */
    public int baseThreatRadius = 22;
    /** Squads deal with armed enemies within this many cells before anything else. */
    public int engageRadius = 8;
    private final int threatScanInterval = 60;
    int threatScanTicks = 0;

    int assignRolesTicks = 0;
    int baseRegenTicks = 0;
    int rushTicks = 0;
    int attackForceTicks = 0;

    public AIPlayer(World w, String name, Alignment side, Color color) {
	super(w, name, side, color);

	loadAIRules(name);

	this.bb = new BaseBuilder(this);
	this.defensePlanner = new DefensePlanner(this);
    }

    private void loadAIRules(String name) {
	this.buildingCommonNames = new HashMap<>();
	this.unitCommonNames = new HashMap<>();
	this.buildingLimits = new HashMap<>();
	this.buildingFractions = new HashMap<>();
	this.unitsToBuild = new HashMap<>();

	InputStream input = null;
	Map<String, Object> map = null;
	try {
	    input = new FileInputStream(new File(ResourceManager.AI_FOLDER + name + ".yaml"));

	    Yaml yaml = new Yaml();
	    map = (Map) yaml.load(input);	   

	    // Load buildings common names
	    Map<String, Object> buildingsCommonNamesMap = (Map) map.get("BuildingCommonNames");
	    for (Entry e : buildingsCommonNamesMap.entrySet()) {
		String[] names = ((String) e.getValue()).split(",");

		this.buildingCommonNames.put((String) e.getKey(), names);
	    }

	    // Load units common names
	    Map<String, Object> unitsCommonNamesMap = (Map) map.get("UnitsCommonNames");
	    for (Entry e : unitsCommonNamesMap.entrySet()) {
		String[] names = ((String) e.getValue()).split(",");

		this.buildingCommonNames.put((String) e.getKey(), names);
	    }	 

	    // Load building limits
	    Map<String, Object> buildingLimitsMap = (Map) map.get("BuildingLimits");
	    for (Entry e : buildingLimitsMap.entrySet()) {
		Integer limit = (Integer) e.getValue();

		this.buildingLimits.put((String) e.getKey(), limit);
	    }		    

	    // Load building fractions
	    Map<String, Object> buildingFractionsMap = (Map) map.get("BuildingFractions");
	    for (Entry e : buildingFractionsMap.entrySet()) {
		String percentageStr = (String) e.getValue();
		Float percentageValue = Float.valueOf(percentageStr.replace("%", ""));

		this.buildingFractions.put((String) e.getKey(), percentageValue / 100.0f);
	    }	

	    // Load units building fractions
	    Map<String, Object> unitsToBuildMap = (Map) map.get("UnitsToBuild");
	    for (Entry e : unitsToBuildMap .entrySet()) {
		String percentageStr = (String) e.getValue();
		Float percentageValue = Float.valueOf(percentageStr.replace("%", ""));

		this.unitsToBuild.put((String) e.getKey(), percentageValue / 100.0f);
	    }		    

	    this.squadSize = intValue(map, "SquadSize", this.squadSize);
	    this.maxBuildings = intValue(map, "MaxBuildings", this.maxBuildings);
	    this.maxDefenses = intValue(map, "MaxDefenses", this.maxDefenses);
	    loadCombatTuning(map);
	    loadDefenseTuning(map);
	} catch (IOException e) {
	    e.printStackTrace();
	} finally {
	    if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
	}

        this.idleBaseUnitsMaximum = Math.max(this.idleBaseUnitsMaximum, this.squadSize + 4);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(Map<String, Object> root, String key) {
        Object value = root.get(key);
        return (value instanceof Map) ? (Map<String, Object>) value : null;
    }

    private static int intValue(Map<String, Object> map, String key, int defaultValue) {
        Object value = map.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private void loadCombatTuning(Map<String, Object> root) {
        Map<String, Object> combat = section(root, "CombatTuning");
        if (combat == null) {
            return;
        }

        this.retreatHealthPercent = intValue(combat, "RetreatHealthPercent", this.retreatHealthPercent);
        this.retreatCasualtyPercent = intValue(combat, "RetreatCasualtyPercent", this.retreatCasualtyPercent);
        this.reengageHealthPercent = intValue(combat, "ReengageHealthPercent", this.reengageHealthPercent);
        this.minAttackSquadSize = intValue(combat, "MinAttackSquadSize", this.minAttackSquadSize);
        this.recoverTimeoutTicks = intValue(combat, "RecoverTimeoutTicks", this.recoverTimeoutTicks);
        this.baseRegenInterval = intValue(combat, "BaseRegenInterval", this.baseRegenInterval);
        this.baseRegenHp = intValue(combat, "BaseRegenHp", this.baseRegenHp);
        this.baseRegenRadius = intValue(combat, "BaseRegenRadius", this.baseRegenRadius);
    }

    private void loadDefenseTuning(Map<String, Object> root) {
        Map<String, Object> defense = section(root, "Defense");
        if (defense == null) {
            return;
        }

        this.defenseMinRadius = intValue(defense, "MinRadius", this.defenseMinRadius);
        this.defenseMaxRadius = intValue(defense, "MaxRadius", this.defenseMaxRadius);
        this.defenseMinSpacing = intValue(defense, "MinSpacing", this.defenseMinSpacing);
        this.defenseOverlapTarget = intValue(defense, "OverlapTarget", this.defenseOverlapTarget);
        this.defenseThreatRadius = intValue(defense, "ThreatRadius", this.defenseThreatRadius);
    }

    @Override
    public void spawn() {
	super.spawn();

	this.defenseCenter = this.getPlayerSpawnPoint();
	this.enabled = true;
    }

    @Override
    public void update() {
	super.update();

	Profiler.getInstance().startForSection("AI");
	if (!this.enabled) {
	    return;
	}

	this.ticks++;

	if (this.ticks == 1) {
	    this.findAndDeployAllMcv();
	}

	if (this.ticks % this.feedbackTime == 0) {
	    this.productUnits();
	}

	this.bb.update();
        assignRolesToIdleUnits();
	if (this.ticks % 300 == 0) dbgStats();
	Profiler.getInstance().stopForSection("AI");
    }

    private void dbgStats() {
	int units = 0, bld = 0, def = 0, harv = 0;
	for (Entity e : entities) {
	    if (e.isDead()) continue;
	    if (e instanceof EntityHarvester) harv++;
	    else if (e instanceof MobileEntity) units++;
	    else if (e instanceof EntityBuilding && !(e instanceof EntityBuildingProgress)) { bld++; if (e instanceof cr0s.javara.entity.IDefense) def++; }
	}
	StringBuilder sq = new StringBuilder();
	for (Squad s : this.squads) {
	    Object st = s.getFsm().getCurrentState();
	    Object t = s.getTarget() == null ? null : s.getTarget().getTargetEntity();
	    sq.append(s.getType()).append(":").append(s.getLivingCount()).append(":").append(st == null ? "legacy" : st.getClass().getSimpleName()).append("->").append(t == null ? "-" : t.getClass().getSimpleName()).append(" ");
	}
	LOG.info("DBGAI " + this.name + "#" + (hashCode() % 1000) + " t=" + ticks + " cash=" + getBase().getCash() + " units=" + units + " harv=" + harv + " idle=" + unitsHangingAroundTheBase.size() + " bld=" + bld + " def=" + def + " squads=[" + sq + "]");
    }

    public void findAndDeployAllMcv() {
	for (Entity e : entities) {
	    if (e.isDead() || !(e instanceof EntityMcv)) {
		continue;
	    }

	    EntityMcv mcv = (EntityMcv) e;

	    // It's our, deploy
            if (!mcv.canDeploy()) { // cant deploy in current location, choose another
                Pos desiredLocation = this.chooseBuildLocation("fact", false, BuildingType.NORMAL);
                mcv.resolveOrder(new Order("Move", mcv, desiredLocation, true));
            }

            mcv.resolveOrder(new Order("Deploy", mcv, null, true));
	}	
    }

    public int countBuildings(String frac, Player owner) {
	int result = 0;

	for (EntityBuilding b : owner.getBase().getBuildings()) {
	    if (b.owner == owner 
		    && b.getName().equals(frac)) {
		result++;
	    }
	}

	// Also check current building progress
	for (EntityBuildingProgress b : owner.getBase().getCurrentlyBuilding()) {
	    if (b.getTargetBuilding().getName().equals(frac)) {
		result++;
	    }
	}

	return result;
    }

    private int countUnits(String unit, Player owner) {
	int result = 0;

	for (Entity e : this.world.getEntitiesList()) {
	    if (!(e instanceof EntityActor)) {
		continue;
	    }

	    EntityActor a = (EntityActor) e;

	    if (a.owner == owner && a.getName().equals(unit)) {
		result++;
	    }
	}

	return result;
    }    

    private Integer countBuildingByCommonName(String commonName, Player owner) {
	if (!this.buildingCommonNames.containsKey(commonName)) {
	    return null;
	}

	int result = 0;

	for (EntityBuilding b : owner.getBase().getBuildings()) {
	    if (b.owner == owner) {
		for (String name : this.buildingCommonNames.get(commonName)) {
		    if (name.equals(b.getName())) {
			result++;
		    }
		}
	    }
	}

	return result;
    }

    private boolean hasAdequateFact() {
	return (this.getBase().isAlliedCYPresent || this.getBase().isSovietCYPresent) 
		|| (!this.getBase().isAlliedWarFactoryPresent && !this.getBase().isSovietWarFactoryPresent);
    }

    public boolean hasAdequateProc() {
	return this.countBuildingByCommonName("Refinery", this) > 0 ||
		this.countBuildingByCommonName("Power", this) == 0;
    }

    public boolean hasMinimumProc() {
	return this.countBuildingByCommonName("Refinery", this) >= 2 ||
		this.countBuildingByCommonName("Power", this) == 0 ||
		this.countBuildingByCommonName("Barracks", this) == 0;
    }

    public boolean hasAdequateAirUnits(EntityActor a) {
	// TODO: finish it after air units being added
	return true;
    }

    private Pos findPosForBuilding(String actorType, final Pos center, final Pos target, final int minRange, final int maxRange, final boolean distanceToBaseIsImportant) {
	ArrayList<Pos> cells = world.chooseTilesInAnnulus(center, minRange, maxRange);

	if (!center.equals(target)) {
	    Collections.sort(cells, new Comparator<>() {

		@Override
		public int compare(Pos p1, Pos p2) {
		    return Double.compare(p1.distanceToSq(target), p2.distanceToSq(target));
		}

	    });
	} else {
	    // Shuffling is needed to make sure bot place building in random location at the base
	    Collections.shuffle(cells, World.random);
	}

	EntityActor b = this.getBase().getProductionQueue().getBuildableActorByName(actorType);
	if (b == null || !(b instanceof EntityBuilding)) {
	    return null;
	}

	for (Pos cell : cells) {
	    if (!this.getBase().isPossibleToBuildHere(cell, (EntityBuilding) b)) {
		continue;
	    }

	    if (distanceToBaseIsImportant && !this.getBase().checkBuildingDistance(cell, false)) {
		continue;
	    }

	    return cell;
	}

	return null;
    }

    public ArrayList<EntityActor> findClosestEnemy(final Pos center) {
        if (center == null) {
            return new ArrayList<>();
        }

        ArrayList<EntityActor> all = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            if (!p.isEnemyFor(this)) {
                continue;
            }
            all.addAll(this.findClosestEnemy(center, p, 20000000));
        }

        all.sort((a, b) -> Double.compare(
                a.getPosition().distanceToSq(center),
                b.getPosition().distanceToSq(center)));
        return all;
    }

    public Pos chooseBuildLocation(String actorType, boolean distanceToBaseIsImportant, BuildingType type) {
	switch (type) {
            case DEFENSIVE:
                Pos base = this.getPlayerSpawnPoint();
                if (base == null) {
                    return null;
                }
                if (this.defenseCenter == null) {
                    this.defenseCenter = base;
                }

                Pos planned = this.defensePlanner.chooseCell(actorType);
                if (planned != null) {
                    return planned;
                }

                if (World.random.nextInt(100) >= 30) {
                    ArrayList<EntityActor> closestEnemy = this.findClosestEnemy(this.defenseCenter);
                    Pos targetCell = closestEnemy.isEmpty() ? base : closestEnemy.get(0).getCellPosition();
                    return this.findPosForBuilding(actorType, this.defenseCenter, targetCell,
                            this.minimumDefenseRadius, this.maximumDefenseRadius, distanceToBaseIsImportant);
                } else {
                    return this.findPosForBuilding(actorType, base, base, 0, this.maxBaseRadius, false);
                }

            case NORMAL:
                return this.findPosForBuilding(actorType, this.getPlayerSpawnPoint(), this.getPlayerSpawnPoint(), 0, distanceToBaseIsImportant ? this.maxBaseRadius : world.MAX_RANGE, distanceToBaseIsImportant);

            case REFERENCES:
                // Choose set of cells with resources nearby the base inside buildable area
                ArrayList<Pos> resourceTiles = world.chooseTilesInCircle(this.getPlayerSpawnPoint(), this.maxBaseRadius, new CellChooser() {
                    @Override
                    public boolean isCellChoosable(Pos cellPos) {
                        return !world.getMap().getResourcesLayer().isCellEmpty(cellPos);
                    }
                });

                for (Pos c : resourceTiles) {
                    Pos found = this.findPosForBuilding(actorType, c, this.getPlayerSpawnPoint(), 0, this.maxBaseRadius, false);

                    if (found != null) {
                        return found;
                    }
                }

                // Try to find a free spot somewhere else in the base
                return this.findPosForBuilding(actorType, this.getPlayerSpawnPoint(), this.getPlayerSpawnPoint(), 0, this.maxBaseRadius, false);

            default:
                break;
	}

	return null;
    }

    @Override
    public void notifyDamaged(Entity who, EntityActor by, int amount, Warhead warhead) {
	if (!who.isDead() && who.owner == this && by != null && amount > 0 && warhead != null) {
	    if (who instanceof EntityBuilding entityBuilding) { // Defense our buildings
		if (who instanceof EntityBuildingProgress entityBuildingProgress) {
		    who = entityBuildingProgress.getTargetBuilding();
		}

		this.defenseCenter = entityBuilding.getCellPosition();

		// Try to repair building
		if (this.shoudlRepairBuildings) {
		    this.getBase().repairBuilding(entityBuilding);
		}
	    }

	    if (amount > 0) {
		if (this.aggro.containsKey(by.owner)) {
		    Enemy e = new Enemy(this.aggro.get(by.owner).aggro + amount);
		    this.aggro.remove(by.owner);
		    this.aggro.put(by.owner, e);
		} else {
		    this.aggro.put(by.owner, new Enemy(amount));
		}
	    }
	    
	    // Protect our harvesters and buildings
	    if (((who instanceof EntityHarvester) || (who instanceof EntityBuilding))
		    && by.owner != null && by.owner.isEnemyFor(this)) {
		this.defenseCenter = ((EntityActor) who).getCellPosition();
		this.protectOwn(by);
	    }
	}
    }

    private ArrayList<EntityActor> chooseEnemyTarget() {
	//if (this.winState != WinState.UNDEFINED) {
	//	return null;
	//}

	ArrayList<Player> players = world.getPlayers();
	enemies = new ArrayList<>();
	for (Player p : players) {
	    if (p.isEnemyFor(this)) {
		enemies.add(p);
	    }
	}

	if (enemies.isEmpty()) {
	    return new ArrayList<>();
	}

	Collections.sort(enemies, new Comparator<>() {
	    @Override
	    public int compare(Player p1, Player p2) {
		if (AIPlayer.this.aggro.containsKey(p1) && AIPlayer.this.aggro.containsKey(p2)) {
		    return Float.compare(AIPlayer.this.aggro.get(p1).aggro, AIPlayer.this.aggro.get(p2).aggro);
		}

		return 0;
	    }
	});

	// Pick someting to attack owned by that player
	Player enemy = enemies.get(0);
	ArrayList<EntityActor> target = this.findClosestEnemy(this.getPlayerSpawnPoint(), enemy, 20000000);

	if (target.isEmpty()) {
	    // Assume that enemy has nothing, cool off on attacks
	    if (this.aggro.containsKey(enemy)) {
		float aggroVal = this.aggro.get(enemy).aggro;
		this.aggro.remove(enemy);

		aggroVal = aggroVal / 2 - 1;
		this.aggro.put(enemy, new Enemy(aggroVal));
	    }
	}

	// Bump that aggro to avoid changing our mind
	if (enemies.size() > 1) {
	    if (this.aggro.containsKey(enemy)) {
		float aggroVal = this.aggro.get(enemy).aggro;
		this.aggro.remove(enemy);
		this.aggro.put(enemy, new Enemy(++aggroVal));
	    }	    
	}

	return target;
    }

    public ArrayList<EntityBuilding> findEnemyConstructionYards() {
	ArrayList<EntityBuilding> result = new ArrayList<>();

	for (Player p : this.world.getPlayers()) {
	    if (!p.isEnemyFor(this)) {
		continue;
	    }

	    for (Entity e : p.entities) {
		if (e.isDead() || !(e instanceof EntityConstructionYard)) {
		    continue;
		}

		EntityConstructionYard yard = (EntityConstructionYard) e;
		if (yard.owner == null || !yard.owner.isEnemyFor(this)) {
		    continue;
		}

		result.add(yard);
	    }
	}

	return result;
    }

    public void cleanSquads() {
	ArrayList<Squad> newSquads = new ArrayList<>();
	for (Squad s : this.squads) {
	    if (s.isValid()) {
		newSquads.add(s);
	    }
	}

	this.squads = newSquads;
	for (Squad s : this.squads) {
	    s.removeDeadAndNotOwnUnits();
	}
    }

    public void reinforceSquad(Squad squad) {
	int missing = squad.getDesiredSize() - squad.getLivingCount();
	if (missing <= 0) {
	    return;
	}

	ArrayList<EntityActor> idleSnapshot = new ArrayList<>(this.unitsHangingAroundTheBase);
	for (EntityActor unit : idleSnapshot) {
	    if (missing <= 0) {
		break;
	    }
	    if (unit.isDead() || unit.owner != this || !(unit instanceof ICanAttack)) {
		continue;
	    }
	    if (unit instanceof EntityHarvester || unit instanceof EntityBuilding) {
		continue;
	    }
	    squad.addUnit(unit);
	    this.unitsHangingAroundTheBase.remove(unit);
	    missing--;
	}
    }

    public void disbandSquad(Squad squad) {
	for (EntityActor unit : squad.getUnits()) {
	    if (!unit.isDead() && unit.owner == this) {
		unit.cancelActivity();
		this.unitsHangingAroundTheBase.add(unit);
	    }
	}
	this.squads.remove(squad);
	if (this.explorationSquad == squad) {
	    this.explorationSquad = null;
	}
    }

    public Squad getSquadOfType(SquadType type) {
	for (Squad s : this.squads) {
	    if (s.getType() == type) {
		return s;
	    }
	}

	return null;
    }

    public ArrayList<Squad> getSquads() {
	return this.squads;
    }

    public Pos getDefenseCenter() {
	return this.defenseCenter;
    }

    public DefensePlanner getDefensePlanner() {
	return this.defensePlanner;
    }

    public Squad registerNewSquad(SquadType type) {
	return this.registerNewSquad(type, null);
    }

    public Squad registerNewSquad(SquadType type, EntityActor target) {
	Squad s = new Squad(this, type, target);
	squads.add(s);

	return s;
    }

    private ArrayList<EntityActor> cleanFromDeadAndNotOwn(ArrayList<EntityActor> list) {
	ArrayList<EntityActor> newList = new ArrayList<>();
	for (EntityActor a : list) {
	    if (!a.isDead() && a.owner == this) {
		newList.add(a);
	    }
	}

	return newList;
    }

    void assignRolesToIdleUnits() {
	this.cleanSquads();
	this.activeUnits = cleanFromDeadAndNotOwn(this.activeUnits);
	this.unitsHangingAroundTheBase = cleanFromDeadAndNotOwn(this.unitsHangingAroundTheBase);

	if (--this.baseRegenTicks <= 0) {
	    this.baseRegenTicks = this.baseRegenInterval;
	    this.regenerateBaseUnits();
	}

	if (--this.threatScanTicks <= 0) {
	    this.threatScanTicks = this.threatScanInterval;
	    this.scanBaseThreats();
	}

	if (--this.rushTicks <= 0) {
	    this.rushTicks = this.rushInterval;

	    this.tryToRushAttack();
	}

	if (--this.attackForceTicks <= 0) {
	    this.attackForceTicks = this.attackForceInterval;

	    for (Squad s : new ArrayList<>(this.squads)) {
		s.update();
	    }
	}

	if (--this.assignRolesTicks > 0) {
	    return;
	}

	this.assignRolesTicks = this.assignRolesInterval;

	this.giveOrdersToIdleHarvesters();
	this.findNewUnits();
	this.createAttackForce();
	this.createExplorationSquad();
	this.findAndDeployAllMcv();
    }

    public void regenerateBaseUnits() {
	Pos spawn = this.getPlayerSpawnPoint();
	if (spawn == null) {
	    return;
	}

	double radius = this.baseRegenRadius * 24.0;
	for (Entity entity : this.entities) {
	    if (!(entity instanceof MobileEntity unit) || entity.isDead()) {
		continue;
	    }
	    if (unit.owner != this || !unit.isIdle()) {
		continue;
	    }
	    if (unit.getHp() <= 0 || unit.getHp() >= unit.getMaxHp()) {
		continue;
	    }
	    if (unit.getPosition().distanceTo(spawn) > radius) {
		continue;
	    }
	    unit.setHp(Math.min(unit.getMaxHp(), unit.getHp() + this.baseRegenHp));
	}
    }

    public void createAttackForce() {
	ArrayList<EntityActor> candidates = new ArrayList<>();
	for (EntityActor unit : this.unitsHangingAroundTheBase) {
	    if (!unit.isDead() && unit.owner == this && unit instanceof ICanAttack) {
		candidates.add(unit);
	    }
	}

	int threshold = this.squadSize + World.random.nextInt(4);
	if (candidates.size() < threshold) {
	    return;
	}

	Squad attackForce = this.registerNewSquad(SquadType.ASSAULT);
	for (EntityActor unit : candidates) {
	    attackForce.addUnit(unit);
	    this.unitsHangingAroundTheBase.remove(unit);
	}

	attackForce.getFsm().changeState(attackForce, new GroundCombatState(), false);
    }

    public void createExplorationSquad() {
	if (this.explorationSquad != null && !this.explorationSquad.isValid()) {
	    this.explorationSquad = null;
	}
	if (this.explorationSquad != null) {
	    return;
	}
	ArrayList<EntityActor> scouts = new ArrayList<>();
	for (EntityActor a : this.unitsHangingAroundTheBase) {
	    if (a instanceof ICanAttack && !a.isDead()) {
		scouts.add(a);
		if (scouts.size() >= 4) {
		    break;
		}
	    }
	}
	if (scouts.isEmpty()) {
	    return;
	}
	this.explorationSquad = this.registerNewSquad(SquadType.EXPLORATION);
	for (EntityActor a : scouts) {
	    this.explorationSquad.addUnit(a);
	    this.unitsHangingAroundTheBase.remove(a);
	}
	this.explorationSquad.getFsm().changeState(this.explorationSquad, new ExplorationState(), false);
    }

    public void findNewUnits() {
	ArrayList<EntityActor> newUnits = new ArrayList<>();

	for (Entity e : entities) {
	    if (e.isDead() || !(e instanceof MobileEntity)) {
		continue;
	    }

	    EntityActor a = (EntityActor) e;
	    if (a.owner == this && !this.activeUnits.contains(a)) {
		newUnits.add(a);
	    }
	}

	this.homeHackers.removeIf(h -> h.isDead() || h.owner != this);
	for (EntityActor a : newUnits) {
	    if (a instanceof EntityHarvester) {
		a.resolveOrder(new Order("Harvest", a, null, false));
	    } else if (a instanceof EntityHacker && this.homeHackers.size() < MAX_HOME_HACKERS) {
		// Hackers earn money standing still: keep them out of squads.
		this.homeHackers.add((EntityHacker) a);
		this.sendHackerHome(a);
	    } else {
		this.unitsHangingAroundTheBase.add(a);
	    }

	    // TODO: register squad for aircraft

	    this.activeUnits.add(a);
	}
    }

    /** Walks a hacker to a free spot a few cells from the construction yard. */
    private void sendHackerHome(EntityActor hacker) {
	EntityBuilding home = null;
	for (EntityBuilding b : this.getBase().getBuildings()) {
	    if (b.isDead()) {
		continue;
	    }
	    if (b instanceof EntityConstructionYard) {
		home = b;
		break;
	    }
	    if (home == null) {
		home = b;
	    }
	}
	if (home == null) {
	    return; // no base: just stand and hack where it is
	}
	double angle = this.homeHackers.size() * (Math.PI * 2 / MAX_HOME_HACKERS);
	double dist = 3 * 24;
	Pos c = home.getPosition();
	Pos spot = new Pos(c.getX() + Math.cos(angle) * dist, c.getY() + Math.sin(angle) * dist);
	hacker.resolveOrder(new Order("Move", hacker, spot));
    }

    /** Hackers this AI keeps at home to make money. */
    public java.util.List<EntityHacker> getHomeHackers() {
	return this.homeHackers;
    }

    private void giveOrdersToIdleHarvesters() {
	for (EntityActor a : this.activeUnits) {
	    if (!(a instanceof EntityHarvester)) {
		continue;
	    }

	    EntityHarvester harv = (EntityHarvester) a;

	    if (!harv.isIdle()) {
		Activity act = a.getCurrentActivity();

		// Skip working harvester
		if (!(act instanceof Wait)
			&& (act.nextActivity == null || !(act.nextActivity instanceof FindResources))) {
		    continue;
		}
	    }

	    if (!harv.isEmpty()) {
		continue;
	    }

	    harv.resolveOrder(new Order("Harvest", harv, null, false));
	}
    }

    public void tryToRushAttack() {
        Squad assault = null;
        for (Squad squad : this.squads) {
            if (squad.getType() == SquadType.ASSAULT
                    && squad.isValid()
                    && squad.getFsm().getCurrentState() instanceof GroundCombatState) {
                assault = squad;
                break;
            }
        }

        if (assault == null) {
            return;
        }

        // Keep a squad on the target it is already working on; switching every
        // rush interval made squads turn around half way to their target.
        if (assault.targetIsValid()) {
            return;
        }

        EntityActor target = this.chooseSquadTarget(assault, null);
        if (target == null) {
            ArrayList<EntityActor> enemies = chooseEnemyTarget();
            if (enemies.isEmpty()) {
                return;
            }
            target = enemies.get(0);
        }

        assault.setTarget(target);
    }

    void protectOwn(EntityActor attacker) {
	if (attacker == null || attacker.isDead()) {
	    return;
	}

	Squad protectSquad = this.getSquadOfType(SquadType.PROTECTION);

	if (protectSquad == null) {
	    protectSquad = this.registerNewSquad(SquadType.PROTECTION, null);
	    protectSquad.getFsm().changeState(protectSquad, new GroundDefendState(), false);
	}

	this.recruitDefenders(protectSquad);

	if (!protectSquad.targetIsValid()) {
	    protectSquad.setTarget(attacker);
	}
    }

    /**
     * Moves idle armed units at the base into the protection squad. Units
     * already in an attack or exploration squad are left alone.
     */
    public void recruitDefenders(Squad protectSquad) {
	Pos spawn = this.getPlayerSpawnPoint();
	double radius = this.protectUnitScanRadius * 24.0 + this.baseThreatRadius * 24.0;
	for (EntityActor a : new ArrayList<>(this.unitsHangingAroundTheBase)) {
	    if (a.isDead() || a.owner != this || !(a instanceof ICanAttack)
		    || a instanceof EntityBuilding || a instanceof EntityHarvester) {
		continue;
	    }
	    if (spawn != null && a.getPosition().distanceTo(spawn) > radius) {
		continue;
	    }
	    protectSquad.addUnit(a);
	    this.unitsHangingAroundTheBase.remove(a);
	}
    }

    /** Looks for enemies inside the base and calls defenders before anything is hit. */
    public void scanBaseThreats() {
	EntityActor threat = this.findBaseThreat();
	if (threat != null) {
	    this.defenseCenter = threat.getCellPosition();
	    this.protectOwn(threat);
	}
    }

    /** Nearest enemy unit inside {@link #baseThreatRadius} of the spawn, or null. */
    public EntityActor findBaseThreat() {
	return this.findBaseThreat(null);
    }

    /**
     * Nearest enemy unit inside {@link #baseThreatRadius} of the spawn that
     * {@code squad} can hit (any, if squad is null), or null.
     */
    public EntityActor findBaseThreat(Squad squad) {
	Pos spawn = this.getPlayerSpawnPoint();
	if (spawn == null) {
	    return null;
	}
	double radius = this.baseThreatRadius * 24.0;
	EntityActor best = null;
	double bestD = Double.MAX_VALUE;
	for (EntityActor a : this.enemyActors()) {
	    if (!(a instanceof MobileEntity)) {
		continue;
	    }
	    double d = a.getPosition().distanceTo(spawn);
	    if (d <= radius && d < bestD && (squad == null || squadCanHit(squad, a))) {
		bestD = d;
		best = a;
	    }
	}
	return best;
    }

    /** All living enemy actors that can actually be damaged. */
    public ArrayList<EntityActor> enemyActors() {
	ArrayList<EntityActor> result = new ArrayList<>();
	for (Player p : this.world.getPlayers()) {
	    if (p == this || !p.isEnemyFor(this)) {
		continue;
	    }
	    for (Entity e : p.entities) {
		if (e.isDead() || !(e instanceof EntityActor a)) {
		    continue;
		}
		// Building sites are invulnerable: attacking one never ends.
		if (a instanceof EntityBuildingProgress || a.getInvuln()) {
		    continue;
		}
		result.add(a);
	    }
	}
	return result;
    }

    /** True if at least one living member of the squad has a weapon that works against the target. */
    public static boolean squadCanHit(Squad squad, EntityActor target) {
	for (EntityActor u : squad.getUnits()) {
	    if (u.isDead() || !(u instanceof ICanAttack ica) || ica.getAttackStrategy() == null) {
		continue;
	    }
	    for (Armament arma : ica.getAttackStrategy().armaments) {
		if (arma.getWeapon().isValidAgainst(target)) {
		    return true;
		}
	    }
	}
	return false;
    }

    /** True for enemies that shoot back: armed units and defensive buildings. */
    public static boolean isArmedThreat(EntityActor a) {
	if (a instanceof Defensive) {
	    return true;
	}
	return a instanceof MobileEntity && a instanceof ICanAttack;
    }

    /** Nearest armed enemy within {@code radiusCells} of {@code center} that the squad can hit. */
    public EntityActor nearestArmedThreat(Squad squad, Pos center, double radiusCells) {
	if (center == null) {
	    return null;
	}
	double radius = radiusCells * 24.0;
	EntityActor best = null;
	double bestD = Double.MAX_VALUE;
	for (EntityActor a : this.enemyActors()) {
	    if (!isArmedThreat(a)) {
		continue;
	    }
	    double d = a.getPosition().distanceTo(center);
	    if (d <= radius && d < bestD && squadCanHit(squad, a)) {
		bestD = d;
		best = a;
	    }
	}
	return best;
    }

    /**
     * Picks a target for an attacking squad. Another squad's target wins, so
     * forces fight together; otherwise the closest enemy, weighted so that
     * production, economy and defences come before walls.
     */
    public EntityActor chooseSquadTarget(Squad squad, java.util.Set<EntityActor> ignore) {
	for (Squad other : this.squads) {
	    if (other == squad || other.getType() != SquadType.ASSAULT || !other.targetIsValid()) {
		continue;
	    }
	    if (other.getTarget().getTargetEntity() instanceof EntityActor t
		    && !t.isDead() && (ignore == null || !ignore.contains(t))
		    && !(t instanceof EntityBuildingProgress) && squadCanHit(squad, t)) {
		return t;
	    }
	}

	Pos from = squad.getCenter();
	if (from == null) {
	    from = this.getPlayerSpawnPoint();
	}
	if (from == null) {
	    return null;
	}

	EntityActor best = null;
	double bestScore = Double.MAX_VALUE;
	for (EntityActor a : this.enemyActors()) {
	    if (ignore != null && ignore.contains(a)) {
		continue;
	    }
	    if (!squadCanHit(squad, a)) {
		continue;
	    }
	    double score = a.getPosition().distanceTo(from) * targetWeight(a);
	    if (score < bestScore) {
		bestScore = score;
		best = a;
	    }
	}
	return best;
    }

    /** Lower is more attractive. Multiplies the distance to a candidate target. */
    static double targetWeight(EntityActor a) {
	if (a instanceof EntityWall) {
	    return 3.0;
	}
	if (isArmedThreat(a)) {
	    return 0.7;
	}
	if (a instanceof EntityConstructionYard || a instanceof cr0s.javara.entity.building.china.TownHall
		|| a instanceof cr0s.javara.entity.building.common.EntityWarFactory
		|| a instanceof cr0s.javara.entity.building.soviet.EntityBarracks) {
	    return 0.6;
	}
	if (a instanceof EntityProc || a instanceof EntityHarvester) {
	    return 0.8;
	}
	return 1.0;
    }

    void productUnits() {
	// Stop building until economy is restored
	if (!this.hasAdequateProc()) {
	    return;
	}

	// If we have no Construction Yards, then build a new MCV
	if (!this.hasAdequateFact() && thereIsNoMcv()) {
	    this.buildVehicle("mcv");
	}

	// Income comes from harvesters, and each refinery only brings one.
	// Without more the AI spends most of the game with no cash. This only
	// takes the vehicle queue; infantry and air keep being built.
	if (this.needsMoreHarvesters()) {
	    this.buildVehicle("harv");
	}

	this.buidUnits(this.unitsHangingAroundTheBase.size() < this.idleBaseUnitsMaximum);
    }

    private void buidUnits(boolean buildRandom) {
	// Randomly choose units category
	int i = World.random.nextInt(4);
	
	ArrayList<String> buildables = new ArrayList<>();

	switch (i) {
	case 0: // Infantry
	    if (this.getBase().getProductionQueue().getCurrentInfantryProduction().isBuilding() && !this.getBase().getProductionQueue().getCurrentInfantryProduction().isReady()) {
		return;
	    }
	    
	    for (String name : this.getBase().getProductionQueue().getBuildables().keySet()) {
		if (this.getBase().isTentPresent && this.getBase().getProductionQueue().alliedInfantry.containsKey(name)) {
		    buildables.add(name);
		} else if (this.getBase().isBarracksPresent && this.getBase().getProductionQueue().sovietInfantry.containsKey(name)) {
		    buildables.add(name);
		}
	    }

	    break;

	case 1: // Vehicles
	    if (this.getBase().getProductionQueue().getCurrentVehicleProduction().isBuilding() && !this.getBase().getProductionQueue().getCurrentVehicleProduction().isReady()) {
		return;
	    }
	    
	    for (String name : this.getBase().getProductionQueue().getBuildables().keySet()) {
		if (this.getBase().isAlliedWarFactoryPresent && this.getBase().getProductionQueue().alliedVehicles.containsKey(name)) {
		    buildables.add(name);
		} else if (this.getBase().isSovietWarFactoryPresent && this.getBase().getProductionQueue().sovietVehicles.containsKey(name)) {
		    buildables.add(name);
		} else if ((this.getBase().isAlliedWarFactoryPresent || this.getBase().isSovietWarFactoryPresent)
			&& this.getBase().getProductionQueue().neutralVehicles.containsKey(name)) {
		    
		}
	    }

	    break;	    

	case 2: // TODO: Naval units
	    break;

	case 3: // TODO: Air units
            if (this.getBase().isAirLinePresent && this.countOwnAircraft() < this.maxAirUnits) {
                for (String name : this.getBase().getProductionQueue().air.keySet()) {
                    // Only offer aircraft whose prerequisites are met.
                    if (this.getBase().getProductionQueue().getBuildables().containsKey(name)) {
                        buildables.add(name);
                    }
                }
            }
	    break;
	}

	// TODO: add non-random build
	if (!buildables.isEmpty()) {
	    String randomName = buildables.get(World.random.nextInt(buildables.size()));
	    LOG.debug("Cash: " + base.getCash());
	    //System.out.println("[AI] Building unit: " + randomName);
	    this.getBase().getProductionQueue().startBuildingActor(this.getBase().getProductionQueue().getBuildables().get(randomName), null);
	}
    }

    public int countOwnHarvesters() {
	int n = 0;
	for (Entity e : this.entities) {
	    if (!e.isDead() && e instanceof EntityHarvester && e.owner == this) {
		n++;
	    }
	}
	return n;
    }

    public int countOwnAircraft() {
	int n = 0;
	for (Entity e : this.entities) {
	    if (!e.isDead() && e instanceof cr0s.javara.entity.aircraft.EntityAircraft && e.owner == this) {
		n++;
	    }
	}
	return n;
    }

    public int countOwnDefenses() {
	int n = 0;
	for (EntityBuilding b : this.getBase().getBuildings()) {
	    if (!b.isDead() && b instanceof cr0s.javara.entity.IDefense) {
		n++;
	    }
	}
	return n;
    }

    public boolean needsMoreHarvesters() {
	Integer refineries = this.countBuildingByCommonName("Refinery", this);
	if (refineries == null || refineries == 0) {
	    return false;
	}
	int wanted = Math.min(this.maxHarvesters, refineries * this.harvestersPerRefinery);
	return this.countOwnHarvesters() < wanted;
    }

    private void buildVehicle(String name) {
	// Buildables are keyed by icon name ("harvicon.shp"), so a bare name
	// like "mcv" never matched and the AI could never rebuild an MCV.
	if (this.getBase().getProductionQueue().isBuildable(name + "icon.shp")
		&& (!this.getBase().getProductionQueue().getCurrentVehicleProduction().isBuilding()
			|| this.getBase().getProductionQueue().getCurrentVehicleProduction().isReady())) {

	    this.getBase().getProductionQueue().startBuildingActor(this.getBase().getProductionQueue().getBuildableActorByName(name), null);
	}
    }

    public void buildInfantry(String name) {
	if (this.getBase().getProductionQueue().isBuildable(name + "icon.shp")
		&& (!this.getBase().getProductionQueue().getCurrentInfantryProduction().isBuilding()
			|| this.getBase().getProductionQueue().getCurrentInfantryProduction().isReady())) {

	    this.getBase().getProductionQueue().startBuildingActor(this.getBase().getProductionQueue().getBuildableActorByName(name), null);
	}	
    }

    public boolean thereIsNoMcv() {
	for (Entity e : this.entities) {
	    if (e == null || e.isDead() || !(e instanceof EntityMcv)) {
		continue;
	    }

	    EntityMcv mcv = (EntityMcv) e;

	    if (mcv.owner == this) {
		return false;
	    }
	}

	return true;
    }
}
