package test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.aircraft.Dragon;
import cr0s.javara.entity.aircraft.EntityDrone;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.building.common.EntityPowerPlant;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Drones fly themselves into buildings, or into anything once badly hurt. */
public class DroneKamikazeTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private World world;
    private AIPlayer me, enemy;

    private EntityDrone newDroneAndEnemy() {
        world = new World("forest-path");
        me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        EntityDrone drone = new EntityDrone(new Pos(12, 20));
        drone.owner = me;
        me.entities.add(drone);
        drone.setAirborne(true);
        drone.setHeading(0); // east, towards the target
        return drone;
    }

    /** Tick the drone like the world does; returns ticks taken until it died. */
    private int flyUntilGone(EntityDrone drone, EntityActor victim) {
        for (int i = 0; i < 1500; i++) {
            world.blockingEntityMap.update();
            if (victim instanceof EntityBuilding b) {
                world.blockingEntityMap.occupyForBuilding(b);
            } else if (!victim.isDead()) {
                world.blockingEntityMap.occupyForMobileEntity((cr0s.javara.entity.MobileEntity) victim);
            }
            drone.updateEntity(16);
            if (drone.isDead()) {
                return i;
            }
        }
        return -1;
    }

    @Test
    public void droneDivesIntoBuilding() {
        EntityDrone drone = newDroneAndEnemy();
        EntityPowerPlant plant = new EntityPowerPlant(new Pos(24, 19));
        plant.owner = enemy;
        enemy.entities.add(plant);
        int before = plant.getHp();

        assertTrue(drone.wantsToDiveAt(new Target(plant)));
        drone.getAttackStrategy().attackTarget(new Target(plant), false, true);
        assertTrue("diving", drone.isDiving());
        int ticks = flyUntilGone(drone, plant);
        assertTrue("drone hit and was lost", ticks > 0);
        assertFalse("removed from its owner's units", me.entities.contains(drone));
        assertTrue("building damaged: " + before + " -> " + plant.getHp(),
                plant.getHp() <= before - 300 || plant.isDead());
    }

    @Test
    public void healthyDroneStrafesTanks() {
        EntityDrone drone = newDroneAndEnemy();
        EntityHeavyTank tank = new EntityHeavyTank(new Pos(24, 20));
        tank.owner = enemy;
        enemy.entities.add(tank);
        assertFalse(drone.wantsToDiveAt(new Target(tank)));
        drone.getAttackStrategy().attackTarget(new Target(tank), false, true);
        assertFalse(drone.isDiving());
        for (int i = 0; i < 120; i++) {
            drone.updateEntity(16);
        }
        assertFalse("still flying", drone.isDead());
    }

    @Test
    public void badlyHurtDroneDivesIntoWhatItIsAttacking() {
        EntityDrone drone = newDroneAndEnemy();
        EntityHeavyTank tank = new EntityHeavyTank(new Pos(24, 20));
        tank.owner = enemy;
        enemy.entities.add(tank);
        tank.renderEntity();
        int before = tank.getHp();
        drone.getAttackStrategy().attackTarget(new Target(tank), false, true);
        drone.updateEntity(16);
        drone.setHp(30); // shot up: 30 of 100

        int ticks = flyUntilGone(drone, tank);
        assertTrue("dove in", ticks > 0);
        assertTrue("tank badly hit: " + before + " -> " + tank.getHp(), tank.getHp() <= before - 400 || tank.isDead());
    }

    @Test
    public void dragonIsNoFasterThanAHeavyTank() {
        Dragon dragon = new Dragon(new Pos(5, 5));
        double tankPixelsPerTick = 24.0 / 12; // heavy tank: 12 ticks per cell
        assertTrue("dragon " + dragon.getFlySpeed() + " px/tick", dragon.getFlySpeed() <= tankPixelsPerTick);
    }

    @Test
    public void newOrdersDoNotCallOffADive() {
        EntityDrone drone = newDroneAndEnemy();
        EntityPowerPlant plant = new EntityPowerPlant(new Pos(24, 19));
        plant.owner = enemy;
        enemy.entities.add(plant);
        drone.getAttackStrategy().attackTarget(new Target(plant), false, true);
        for (int i = 0; i < 10; i++) {
            drone.updateEntity(16);
        }
        drone.cancelActivity(); // e.g. its squad gives it a new order
        drone.moveTo(new Pos(2, 2));
        assertTrue("still goes in and is lost", flyUntilGone(drone, plant) >= 0);
        assertTrue(drone.isDead());
    }

    @Test
    public void droneStillCrashesIfTheTargetDiesFirst() {
        EntityDrone drone = newDroneAndEnemy();
        EntityPowerPlant plant = new EntityPowerPlant(new Pos(24, 19));
        plant.owner = enemy;
        enemy.entities.add(plant);
        drone.getAttackStrategy().attackTarget(new Target(plant), false, true);
        for (int i = 0; i < 10; i++) {
            drone.updateEntity(16);
        }
        plant.setDead(); // someone else destroyed it
        assertTrue("crashes anyway", flyUntilGone(drone, plant) >= 0);
        assertTrue(drone.isDead());
        assertFalse(me.entities.contains(drone));
    }
}
