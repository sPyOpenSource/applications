package cr0s.javara.gameplay;

import java.util.HashMap;

import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.aircraft.Dragon;
import cr0s.javara.entity.aircraft.EntityAircraft;
import cr0s.javara.entity.aircraft.EntityDrone;

import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.building.china.EntityPortal;
import cr0s.javara.entity.building.china.GoldMine;
import cr0s.javara.entity.building.china.InfernoTower;
import cr0s.javara.entity.building.common.EntityAdvPowerPlant;
import cr0s.javara.entity.building.common.EntityConcreteWall;
import cr0s.javara.entity.building.common.EntityHelipad;
import cr0s.javara.entity.building.common.EntityOreSilo;
import cr0s.javara.entity.building.common.EntityPowerPlant;
import cr0s.javara.entity.building.common.EntityProc;
import cr0s.javara.entity.building.common.EntityRadarDome;
import cr0s.javara.entity.building.common.EntityWarFactory;
import cr0s.javara.entity.building.soviet.EntityAirField;
import cr0s.javara.entity.building.soviet.EntityBarracks;
import cr0s.javara.entity.building.soviet.EntityBarredWireWall;
import cr0s.javara.entity.building.soviet.EntityBunker;
import cr0s.javara.entity.building.soviet.EntityFireTurret;
import cr0s.javara.entity.building.soviet.EntityTeslaCoil;

import cr0s.javara.entity.infantry.GLA.EntityGlaRebel;
import cr0s.javara.entity.infantry.GLA.EntityGlaRocketSoldier;
import cr0s.javara.entity.infantry.GLA.EntityGlaTerrorist;
import cr0s.javara.entity.infantry.GLA.EntityGlaWorker;
import cr0s.javara.entity.infantry.EntityDog;
import cr0s.javara.entity.infantry.EntityEngineer;
import cr0s.javara.entity.infantry.EntityHorse;
import cr0s.javara.entity.infantry.EntityHumanoidRobot;
import cr0s.javara.entity.infantry.EntityMedic;
import cr0s.javara.entity.infantry.EntityRobotDog;
import cr0s.javara.entity.infantry.EntityGrenadeTrooper;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityJetpackSoldier;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityRocketTrooper;
import cr0s.javara.entity.infantry.EntitySealForce;
import cr0s.javara.entity.infantry.EntitySniper;
import cr0s.javara.entity.infantry.china.EntityHacker;
import cr0s.javara.entity.infantry.EntitySpy;
import cr0s.javara.entity.infantry.EntityTanya;
import cr0s.javara.entity.vehcle.soviet.EntityTerrorDrone;

import cr0s.javara.entity.vehicle.EntityVehicle;
import cr0s.javara.entity.vehicle.common.EntityHarvester;
import cr0s.javara.entity.vehicle.common.EntityMcv;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;
import cr0s.javara.entity.vehicle.soviet.EntityMammothTank;
import cr0s.javara.entity.vehicle.soviet.EntityMotorbike;
import cr0s.javara.entity.vehicle.soviet.EntityQuad;
import cr0s.javara.entity.vehicle.soviet.EntityV2Launcher;

import cr0s.javara.render.EntityBlockingMap.SubCell;
import cr0s.javara.ui.sbpages.SideBarItemsButton;
import cr0s.javara.util.Pos;

public class ProductionQueue {
    private final Base base;
    private final Player player;

    public HashMap<String, EntityActor> sovietBuildings = new HashMap<>();
    public HashMap<String, EntityActor> alliedBuildings = new HashMap<>();

    public HashMap<String, EntityActor> neutralVehicles = new HashMap<>();
    public HashMap<String, EntityActor> sovietVehicles = new HashMap<>();
    public HashMap<String, EntityActor> alliedVehicles = new HashMap<>();

    public HashMap<String, EntityActor> sovietInfantry = new HashMap<>();
    public HashMap<String, EntityActor> alliedInfantry = new HashMap<>();
    public HashMap<String, EntityActor> air = new HashMap<>();
    
    private final HashMap<String, EntityActor> buildables = new HashMap<>();
    private final Production currentSovietBuilding, currentAlliedBuilding, 
            currentNeutralBuilding, currentVehicle, currentInfantry, currentAir;

    public ProductionQueue(Player p) {
	this.player = p;
	this.base = p.getBase();

	this.currentNeutralBuilding = new Production(this.player);
	this.currentSovietBuilding = new Production(this.player);
	this.currentAlliedBuilding = new Production(this.player);
	this.currentVehicle = new Production(this.player);
	this.currentInfantry = new Production(this.player);
        this.currentAir = new Production(this.player);

	/*
 	addButton(new BuildingSidebarButton("SAM Site", "samicon.shp", this.getPosition(), 0, 0, false));
	addButton(new BuildingSidebarButton("Atom Bomb Silo", "msloicon.shp", this.getPosition(), 1, 0, false));

	addButton(new BuildingSidebarButton("Tesla Coil", "tslaicon.shp", this.getPosition(), 0, 1, false));
	addButton(new BuildingSidebarButton("Iron Curtain", "ironicon.shp", this.getPosition(), 1, 1, false));

	addButton(new BuildingSidebarButton("Flame Tower", "fturicon.shp", this.getPosition(), 0, 2, false));
	addButton(new BuildingSidebarButton("Soviet Tech Center", "stekicon.shp", this.getPosition(), 1, 2, false));

	addButton(new BuildingSidebarButton("Air Field", "afldicon.shp", this.getPosition(), 0, 3, false));
	addButton(new BuildingSidebarButton("Kennel", "kennicon.shp", this.getPosition(), 1, 3, false));

	addButton(new BuildingSidebarButton("Helipad", "hpadicon.shp", this.getPosition(), 0, 4, false));
	addButton(new BuildingSidebarButton("Radar Dome", "domeicon.shp", this.getPosition(), 1, 4, false));

	addButton(new BuildingSidebarButton("Sub Pen", "spenicon.shp", this.getPosition(), 0, 5, false));
	addButton(new BuildingSidebarButton("Service Depot", "fixicon.shp", this.getPosition(), 1, 5, false));

	addButton(new BuildingSidebarButton("War Factory", "weapicon.shp", this.getPosition(), 0, 6, false));
	addButton(new BuildingSidebarButton("Ore Silo", "siloicon.shp", this.getPosition(), 1, 6, false));

	addButton(new BuildingSidebarButton("Advanced Power Plant", "apwricon.shp", this.getPosition(), 0, 7, false));
	addButton(new BuildingSidebarButton("Ore Refinery", "procicon.shp", this.getPosition(), 1, 7, false));

	addButton(new BuildingSidebarButton("Power Plant", "powricon.shp", this.getPosition(), 0, 8, false));
	addButton(new BuildingSidebarButton("Barracks", "barricon.shp", this.getPosition(), 1, 8, false));

	addButton(new BuildingSidebarButton("Wired Fence", "fencicon.shp", this.getPosition(), 0, 9, false));
	addButton(new BuildingSidebarButton("Concrete Wall", "brikicon.shp", this.getPosition(), 1, 9, false));	
	 */
        Pos NULL = new Pos(0, 0);
	this.sovietBuildings.put("fencicon.shp", new EntityBarredWireWall(NULL));
	this.sovietBuildings.put("brikicon.shp", new EntityConcreteWall(NULL));

	this.sovietBuildings.put("powricon.shp", new EntityPowerPlant(NULL));
	this.sovietBuildings.put("barricon.shp", new EntityBarracks(NULL));
	this.sovietBuildings.put("procicon.shp", new EntityProc(NULL));
	this.sovietBuildings.put("apwricon.shp", new EntityAdvPowerPlant(NULL));
	this.sovietBuildings.put("siloicon.shp", new EntityOreSilo(NULL));
	this.sovietBuildings.put("weapicon.shp", new EntityWarFactory(NULL));
	this.sovietBuildings.put("domeicon.shp", new EntityRadarDome(NULL));
	this.sovietBuildings.put("afldicon.shp", new EntityAirField(NULL));
	this.sovietBuildings.put("hpadicon.shp", new EntityHelipad(NULL));
	
	this.sovietBuildings.put("fturicon.shp", new EntityFireTurret(NULL));
	this.sovietBuildings.put("tslaicon.shp", new EntityTeslaCoil(NULL));
	this.sovietBuildings.put("bunkericon.shp", new EntityBunker(NULL));
	this.sovietBuildings.put("goldicon.shp", new GoldMine(NULL));
	this.sovietBuildings.put("portalicon.shp", new EntityPortal(NULL));
        this.sovietBuildings.put("infernoTowericon.shp", new InfernoTower(NULL));
	
	this.alliedBuildings.put("powricon.shp", new EntityPowerPlant(NULL));
	//this.sovietBuildings.put("tenticon.shp", new EntityTent(0f, 0f, this.player.getTeam(), this.player));
	this.alliedBuildings.put("procicon.shp", new EntityProc(NULL));
	this.alliedBuildings.put("apwricon.shp", new EntityAdvPowerPlant(NULL));
	this.alliedBuildings.put("siloicon.shp", new EntityOreSilo(NULL));
	this.alliedBuildings.put("weapicon.shp", new EntityWarFactory(NULL));
	this.alliedBuildings.put("domeicon.shp", new EntityRadarDome(NULL));
	this.alliedBuildings.put("hpadicon.shp", new EntityHelipad(NULL));
	
	/*
	 addButton(new InfantrySidebarButton("", "shokicon.shp", this.getPosition(), 0, 4, false, null));
	
	//addButton(new InfantrySidebarButton("", "icon.shp", this.getPosition(), 1, 5, false, null));
	//addButton(new InfantrySidebarButton("", "icon.shp", this.getPosition(), 1, 5, false, null));
	
	addButton(new InfantrySidebarButton("", "e4icon.shp", this.getPosition(), 0, 6, false, null));
	//addButton(new InfantrySidebarButton("", "icon.shp", this.getPosition(), 1, 6, false, null));
	
	addButton(new InfantrySidebarButton("", "e3icon.shp", this.getPosition(), 0, 7, false, null));
	addButton(new InfantrySidebarButton("", "e7icon.shp", this.getPosition(), 1, 7, false, null));
	
	addButton(new InfantrySidebarButton("", "e2icon.shp", this.getPosition(), 0, 8, false, null));
	//addButton(new InfantrySidebarButton("", "icon.shp", this.getPosition(), 1, 8, false, null));
	
	addButton(new InfantrySidebarButton("", "e1icon.shp", this.getPosition(), 0, 9, false, null));
	addButton(new InfantrySidebarButton("", "e6icon.shp", this.getPosition(), 1, 9, false, null));
	 */
	this.sovietInfantry.put("e1icon.shp", new EntityRifleTrooper(NULL, SubCell.CENTER));
	//this.sovietInfantry.put("e6icon.shp", new EntityEngineer(0.0f, 0.0f, this.player.getTeam(), this.player, SubCell.CENTER));
	this.sovietInfantry.put("e2icon.shp", new EntityGrenadeTrooper(NULL, SubCell.CENTER));
	this.sovietInfantry.put("e3icon.shp", new EntityRocketTrooper(NULL, SubCell.CENTER));
	this.sovietInfantry.put("e5icon.shp", new EntityJetpackSoldier(NULL, SubCell.CENTER));
	this.sovietInfantry.put("spyicon.shp", new EntitySpy(NULL, SubCell.CENTER));
	this.sovietInfantry.put("e6icon.shp", new EntityEngineer(NULL, SubCell.CENTER));
	this.sovietInfantry.put("e7icon.shp", new EntityTanya(NULL, SubCell.CENTER));
	this.sovietInfantry.put("snipericon.shp", new EntitySniper(NULL, SubCell.CENTER));
	this.sovietInfantry.put("sealicon.shp", new EntitySealForce(NULL, SubCell.CENTER));
	this.sovietInfantry.put("spyicon.shp", new EntitySpy(NULL, SubCell.CENTER));
	this.sovietInfantry.put("hackericon.shp", new EntityHacker(NULL, SubCell.CENTER));
	this.sovietInfantry.put("dogicon.shp", new EntityDog(NULL, SubCell.CENTER));
	this.sovietInfantry.put("horseicon.shp", new EntityHorse(NULL, SubCell.CENTER));
	this.sovietInfantry.put("robodogicon.shp", new EntityRobotDog(NULL, SubCell.CENTER));
	this.sovietInfantry.put("terrordroneicon.shp", new EntityTerrorDrone(NULL, SubCell.CENTER));
	this.sovietInfantry.put("medicicon.shp", new EntityMedic(NULL, SubCell.CENTER));
	this.sovietInfantry.put("humanoidroboticon.shp", new EntityHumanoidRobot(NULL, SubCell.CENTER));
        //this.sovietInfantry.put("pandaicon.shp", new Panda(NULL));
	this.sovietInfantry.put("glaRebelicon.shp", new EntityGlaRebel(NULL, SubCell.CENTER));
	this.sovietInfantry.put("glaRocketicon.shp", new EntityGlaRocketSoldier(NULL, SubCell.CENTER));
	this.sovietInfantry.put("glaWorkericon.shp", new EntityGlaWorker(NULL, SubCell.CENTER));
	this.sovietInfantry.put("glaTerroristicon.shp", new EntityGlaTerrorist(NULL, SubCell.CENTER));
		
	// Put neutral common vehicles
	this.neutralVehicles.put("mcvicon.shp", new EntityMcv(NULL));
	this.neutralVehicles.put("harvicon.shp", new EntityHarvester(NULL));
	
	// Put soviet vehicles
	this.sovietVehicles.put("4tnkicon.shp", new EntityMammothTank(NULL));
	this.sovietVehicles.put("3tnkicon.shp", new EntityHeavyTank(NULL));
	this.sovietVehicles.put("quadicon.shp", new EntityQuad(NULL));
	this.sovietVehicles.put("motorbikeicon.shp", new EntityMotorbike(NULL));
	this.sovietVehicles.put("v2rlicon.shp", new EntityV2Launcher(NULL));
        
        this.air.put("dragonicon.shp", new Dragon(NULL));
        this.air.put("droneicon.shp", new EntityDrone(NULL));
    }

    public EntityActor getBuildableActor(SideBarItemsButton texture) {
	return this.buildables.get(texture.getTextureName());
    }

    /**
     * Replicates a new copy of buildable actor by this name
     * @param name name of actor
     * @return new instance of actor
     */
    public EntityActor getBuildableActorByName(String name) {
	EntityActor a = this.buildables.get(name + "icon.shp");
	
	if (a != null) {
	    // Only a template for footprint checks and production. Do not add it
	    // to player.entities: every call used to leave an invisible building
	    // at (0,0) that was ticked and blocked cells for the rest of the game.
	    EntityActor b = a.newInstance();
            b.owner = player;
            return b;
	}
	
	return null;
    }

    public void startBuildingActor(String name, SideBarItemsButton texture) {
	EntityActor target = this.buildables.get(name);
	if (this.isAtUnitLimit(target)) {
	    return;
	}
	
	if (target instanceof EntityBuilding) {
	    getProductionForBuilding(target).startBuildingActor(target, texture);
	} else if (target instanceof EntityVehicle) {
	    this.currentVehicle.startBuildingActor(target, texture);
	} else if (target instanceof EntityInfantry) {
	    this.currentInfantry.startBuildingActor(target, texture);
	}
    }
    
    public void startBuildingActor(EntityActor target, SideBarItemsButton texture) {
	if (this.isAtUnitLimit(target)) {
	    return;
	}
	if (target instanceof EntityBuilding) {
	    getProductionForBuilding(target).startBuildingActor(target, texture);
	} else if (target instanceof EntityVehicle) {
	    this.currentVehicle.startBuildingActor(target, texture);
	} else if (target instanceof EntityInfantry) {
	    this.currentInfantry.startBuildingActor(target, texture);
	} else if (target instanceof EntityAircraft) {
            this.currentAir.startBuildingActor(target, texture);
        }
    }
    
    public EntityActor getCurrentProducingBuilding() {
	if (this.currentAlliedBuilding.getTargetActor() != null) {
	    return this.currentAlliedBuilding.getTargetActor();
	} else if (this.currentSovietBuilding.getTargetActor() != null) {
	    return this.currentSovietBuilding.getTargetActor();
	} else if (this.currentNeutralBuilding.getTargetActor() != null) {
	    return this.currentNeutralBuilding.getTargetActor();
	}
	
	return null;
    }
    
    public Production getProductionForBuilding(EntityActor target) {
	switch (target.unitProductionAlingment) {
            case NEUTRAL:
                return this.currentNeutralBuilding;

            case SOVIET:
                return this.currentSovietBuilding;

            case ALLIED:
                return this.currentAlliedBuilding;
	}	

	return null;
    }

    public void update() {
	updateBuildables();
	
	this.currentNeutralBuilding.update();
	this.currentSovietBuilding.update();
	this.currentAlliedBuilding.update();

	this.currentVehicle.update();
	this.currentInfantry.update();
        this.currentAir.update();
    }

    private void updateBuildables() {
	this.buildables.clear();
	
	addToBuildablesFrom(this.alliedBuildings);
	addToBuildablesFrom(this.sovietBuildings);
	
	addToBuildablesFrom(this.sovietVehicles);
	addToBuildablesFrom(this.alliedVehicles);
	addToBuildablesFrom(this.neutralVehicles);
	
	addToBuildablesFrom(this.sovietInfantry);
	addToBuildablesFrom(this.sovietInfantry);
        
        addToBuildablesFrom(this.air);
    }

    private void addToBuildablesFrom(HashMap<String, EntityActor> map) {
	if (map.isEmpty()) {
	    return;
	}
	
	for (String key : map.keySet()) {
	    EntityActor value = map.get(key);
	
	    if (this.isPrerequisitesSatisfiedFor(value) && !this.isAtUnitLimit(value)) {
		this.buildables.put(key, value);
	    }
	}	
    }
    
    public Production getCurrentSovietBuildingProduction() {
	return this.currentSovietBuilding;
    }

    public Production getCurrentAlliedBuildingProduction() {
	return this.currentAlliedBuilding;
    }    

    public Production getCurrentVehicleProduction() {
	return this.currentVehicle;
    }

    public Production getCurrentInfantryProduction() {
	return this.currentInfantry;
    }    

    public Production getCurrentNeutralBuildingProduction() {
	return this.currentNeutralBuilding;
    }

    /**
     * True when the player already has as many of this unit type as allowed
     * (alive, or in training), e.g. one Tanya per player.
     */
    public boolean isAtUnitLimit(EntityActor e) {
	if (e == null || e.getMaxPerPlayer() <= 0) {
	    return false;
	}
	int count = 0;
	for (cr0s.javara.entity.Entity owned : this.player.entities) {
	    if (!owned.isDead() && owned.getClass() == e.getClass()) {
		count++;
	    }
	}
	for (Production p : new Production[] { this.currentInfantry, this.currentVehicle, this.currentAir }) {
	    if (p != null && (p.isBuilding() || p.isReady()) && p.getTargetActor() != null
		    && p.getTargetActor().getClass() == e.getClass()) {
		count++;
	    }
	}
	return count >= e.getMaxPerPlayer();
    }

    public boolean isPrerequisitesSatisfiedFor(EntityActor e) {
	for (Class c : e.requiredToBuild) {
	    
	    if (!this.player.getBase().getBuildingClasses().contains(c)) {
		return false;
	    }
	}
	
	return true;
    }
    
    public boolean canBuild(EntityActor targetBuilding) {
	if (targetBuilding == null || this.buildables == null) {
	    return false;
	}
	
	return this.buildables.containsKey(targetBuilding.getName() + "icon.shp");
    }
    
    public boolean isBuildable(String name) {
	if (this.buildables == null || this.buildables.isEmpty()) {
	    return false;
	}
	
	return this.buildables.containsKey(name);
    }    
    
    public HashMap<String, EntityActor> getBuildables() {
	return this.buildables;
    }
    
    public EntityActor getCurrentProducingVehicle() {
	return this.currentVehicle.getTargetActor();
    }
}
