package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.aircraft.EntityDrone;
import cr0s.javara.entity.aircraft.Land;
import cr0s.javara.entity.building.soviet.EntityAirField;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Drones can stay up only so long: they fly home, land and refuel. */
public class DroneFuelTest {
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

    private EntityDrone airborneDrone(int cellX, int cellY) {
        world = new World("forest-path");
        me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        EntityDrone drone = new EntityDrone(new Pos(cellX, cellY));
        drone.owner = me;
        me.entities.add(drone);
        drone.setAirborne(true);
        return drone;
    }

    private EntityHeavyTank enemyTank(int cellX, int cellY) {
        EntityHeavyTank tank = new EntityHeavyTank(new Pos(cellX, cellY));
        tank.owner = enemy;
        enemy.entities.add(tank);
        tank.setMaxHp(1_000_000); // outlasts the drone's fuel
        tank.setHp(1_000_000);
        return tank;
    }

    private void tick(EntityDrone drone, EntityHeavyTank tank) {
        world.blockingEntityMap.update();
        world.blockingEntityMap.occupyForMobileEntity(tank);
        drone.updateEntity(16);
    }

    @Test
    public void droneBreaksOffLandsAndRefuelsInTime() {
        EntityDrone drone = airborneDrone(40, 20);
        EntityAirField af = new EntityAirField(new Pos(15, 20));
        af.owner = me;
        me.entities.add(af);
        drone.setHomeBase(af);
        EntityHeavyTank tank = enemyTank(55, 20);
        drone.getAttackStrategy().attackTarget(new Target(tank), false, true);

        int maxAir = 0;
        boolean pulledBack = false;
        int i = 0;
        for (; i < EntityDrone.MAX_AIR_TICKS + 3000 && drone.airborne; i++) {
            tick(drone, tank);
            maxAir = Math.max(maxAir, drone.getAirTicks());
            if (drone.isReturningToRefuel() && !pulledBack) {
                pulledBack = true;
                assertTrue("still had fuel left: " + drone.getAirTicks(),
                        drone.getAirTicks() < EntityDrone.MAX_AIR_TICKS);
                // A new order on the way home is overruled by the fuel gauge.
                drone.getAttackStrategy().attackTarget(new Target(tank), false, true);
                tick(drone, tank);
                assertTrue("back to landing", drone.currentActivity instanceof Land);
            }
        }
        assertFalse("drone survived", drone.isDead());
        assertTrue("headed home to refuel", pulledBack);
        assertFalse("landed after " + i + " ticks", drone.airborne);
        assertTrue("landed within the air time: " + maxAir, maxAir <= EntityDrone.MAX_AIR_TICKS);
        // Finish the roll-out, then sit on the runway refuelling.
        for (int k = 0; k < 600 && drone.currentActivity instanceof Land; k++) {
            tick(drone, tank);
        }
        int used = drone.getAirTicks();
        assertTrue("fuel to take on: " + used, used > EntityDrone.MAX_AIR_TICKS / 2);
        assertTrue("refuelling", drone.isRefuelling());

        // An order given now waits for the tank to fill.
        drone.getAttackStrategy().attackTarget(new Target(tank), false, true);
        Pos parked = drone.getPosition();
        int waited = 0;
        while (drone.isRefuelling() && waited < 10_000) {
            tick(drone, tank);
            waited++;
            assertFalse("no takeoff while refuelling", drone.airborne);
            assertEquals("stays put", parked.getX(), drone.getPosition().getX(), 0.001);
        }
        assertEquals("full tank", 0, drone.getAirTicks());
        int expected = (int) Math.ceil(used * (double) EntityDrone.REFUEL_TICKS / EntityDrone.MAX_AIR_TICKS);
        assertTrue("refuel took " + waited + " ticks, expected about " + expected,
                Math.abs(waited - expected) <= 1);
        assertTrue("takes the order once full", drone.currentActivity != null);
        for (int k = 0; k < 600 && !drone.airborne; k++) {
            tick(drone, tank);
        }
        assertTrue("took off after refuelling", drone.airborne);
    }

    @Test
    public void halfEmptyTankRefuelsInHalfTheTime() {
        EntityDrone drone = airborneDrone(20, 20);
        EntityAirField af = new EntityAirField(new Pos(15, 20));
        af.owner = me;
        me.entities.add(af);
        drone.setHomeBase(af);
        EntityHeavyTank tank = enemyTank(40, 20);
        drone.getAttackStrategy().attackTarget(new Target(tank), false, true);
        for (int i = 0; i < EntityDrone.MAX_AIR_TICKS / 2; i++) {
            tick(drone, tank);
        }
        assertTrue("still flying at half a tank", drone.airborne && !drone.isReturningToRefuel());
        drone.cancelActivity();
        drone.currentActivity = new Land(drone, af);
        for (int k = 0; k < 3000 && !drone.isRefuelling(); k++) {
            tick(drone, tank);
        }
        assertTrue("parked", drone.isRefuelling());
        int waited = 0;
        while (drone.isRefuelling() && waited < 10_000) {
            tick(drone, tank);
            waited++;
        }
        assertTrue("partial refuel took " + waited, waited < EntityDrone.REFUEL_TICKS * 3 / 4
                && waited > EntityDrone.REFUEL_TICKS / 3);
    }

    @Test
    public void droneWithNoAirFieldCrashesWhenOutOfFuel() {
        EntityDrone drone = airborneDrone(40, 20);
        EntityHeavyTank tank = enemyTank(55, 20);
        int i = 0;
        for (; i < EntityDrone.MAX_AIR_TICKS + 100 && !drone.isDead(); i++) {
            tick(drone, tank);
        }
        assertTrue("crashed", drone.isDead());
        assertEquals(EntityDrone.MAX_AIR_TICKS, i);
    }
}
