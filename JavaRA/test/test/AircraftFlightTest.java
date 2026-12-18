package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.entity.aircraft.EntityAircraft;
import cr0s.javara.entity.aircraft.EntityDrone;
import cr0s.javara.entity.aircraft.Land;
import cr0s.javara.entity.building.soviet.EntityAirField;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Order;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Smooth flight, runway takeoff and landing, strafing attacks, target range. */
public class AircraftFlightTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private static double headingDelta(double a, double b) {
        double d = a - b;
        return Math.abs(Math.atan2(Math.sin(d), Math.cos(d)));
    }

    private AIPlayer newAi(World world) {
        AIPlayer ai = new AIPlayer(world, "TestAI", Alignment.SOVIET, Color.RED);
        ai.setSpawn(new Pos(10, 10));
        return ai;
    }

    private EntityDrone newDrone(AIPlayer ai, int cellX, int cellY) {
        EntityDrone drone = new EntityDrone(new Pos(cellX, cellY));
        drone.owner = ai;
        ai.entities.add(drone);
        drone.setHeading(0);
        return drone;
    }

    @Test
    public void droneTurnsGraduallyAndReachesPointBehindIt() {
        AIPlayer ai = newAi(new World("forest-path"));
        EntityDrone drone = newDrone(ai, 40, 40);
        Pos start = drone.getPosition();
        Pos dest = new Pos(start.getX() - 10 * 24.0, start.getY());

        drone.moveTo(dest);
        double maxTurn = 0;
        int ticks = 0;
        while (!drone.isIdle() && ticks++ < 1000) {
            double before = drone.getHeading();
            Pos p = drone.getPosition();
            drone.updateEntity(16);
            maxTurn = Math.max(maxTurn, headingDelta(drone.getHeading(), before));
            assertTrue("aircraft keeps moving while flying", drone.isIdle() || drone.getPosition().distanceTo(p) > 0.5);
        }

        assertTrue("arrived", drone.isIdle());
        double arrive = Math.max(drone.getMinimumEnoughRange() * 24.0, drone.getTurnRadius() * 1.2);
        assertTrue("stopped within arrival range", drone.getPosition().distanceTo(dest) <= arrive + drone.getFlySpeed() + 1);
        assertTrue("turned at most the turn rate per tick", maxTurn <= Math.toRadians(drone.getTurnRateDegrees()) + 1e-6);
    }

    @Test
    public void newDroneRollsDownRunwayThenClimbs() {
        AIPlayer ai = newAi(new World("forest-path"));
        EntityAirField af = new EntityAirField(new Pos(30, 30));
        af.owner = ai;
        EntityDrone drone = newDrone(ai, 0, 0);

        drone.launchFrom(af);
        assertFalse(drone.airborne);
        double runwayY = drone.getPosition().getY();
        double lastX = drone.getPosition().getX();
        double lastStep = 0;
        boolean accelerated = false;

        int ticks = 0;
        while (!drone.airborne && ticks++ < 500) {
            drone.updateEntity(16);
            double x = drone.getPosition().getX();
            assertEquals("stays on the runway centre line", runwayY, drone.getPosition().getY(), 0.5);
            assertTrue("rolls forward", x > lastX);
            if (x - lastX > lastStep + 1e-9 && lastStep > 0) {
                accelerated = true;
            }
            lastStep = x - lastX;
            lastX = x;
        }

        assertTrue(drone.airborne);
        assertTrue("speeds up along the runway", accelerated);
        assertTrue("lifts off past the end of the air field",
                drone.getPosition().getX() > af.boundingBox.getX() + af.boundingBox.getWidth());
    }

    @Test
    public void droneLandsAndParksOnRunway() {
        AIPlayer ai = newAi(new World("forest-path"));
        EntityAirField af = new EntityAirField(new Pos(30, 30));
        af.owner = ai;
        EntityDrone drone = newDrone(ai, 45, 20);
        drone.setHomeBase(af);

        drone.queueActivity(new Land(drone, af));
        int ticks = 0;
        while (!drone.isIdle() && ticks++ < 3000) {
            drone.updateEntity(16);
        }

        assertTrue("finished landing", drone.isIdle());
        assertFalse(drone.airborne);
        Pos p = drone.getPosition();
        assertTrue(p.getX() >= af.boundingBox.getX() && p.getX() <= af.boundingBox.getX() + af.boundingBox.getWidth());
        assertTrue(p.getY() >= af.boundingBox.getY() && p.getY() <= af.boundingBox.getY() + af.boundingBox.getHeight());
        assertEquals(0.0, drone.getHeading(), 1e-9);

        // The next order starts with a takeoff from the runway.
        drone.resolveOrder(new Order("Move", drone, new Pos(60, 30)));
        drone.updateEntity(16);
        assertFalse(drone.airborne);
        assertEquals(p.getY(), drone.getPosition().getY(), 0.5);
    }

    @Test
    public void droneStrafesInsteadOfHovering() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = new AIPlayer(world, "EnemyAI", Alignment.ALLIED, Color.BLUE);
        ai.setTeam(new Team());
        enemy.setTeam(new Team());
        world.getPlayers().add(ai);
        world.getPlayers().add(enemy);
        EntityRifleTrooper target = new EntityRifleTrooper(new Pos(50, 40));
        target.owner = enemy;
        enemy.entities.add(target);

        EntityDrone drone = newDrone(ai, 40, 40);
        drone.resolveOrder(new Order("Attack", drone, null, target));

        double maxDist = 0;
        for (int i = 0; i < 600; i++) {
            Pos p = drone.getPosition();
            drone.updateEntity(16);
            assertTrue("never stops in the air", drone.getPosition().distanceTo(p) > 0.5);
            if (i > 200) {
                maxDist = Math.max(maxDist, drone.getPosition().distanceTo(target.getPosition()));
            }
        }
        assertTrue("keeps making passes near the target", maxDist < 8 * 24);
    }

    @Test
    public void findClosestEnemyRadiusIsInPixels() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = new AIPlayer(world, "EnemyAI", Alignment.ALLIED, Color.BLUE);
        EntityRifleTrooper near = new EntityRifleTrooper(new Pos(23, 20));
        near.owner = enemy;
        enemy.entities.add(near);
        world.getPlayers().add(enemy);

        Pos center = new Pos(20 * 24.0 + 12, 20 * 24.0 + 12);
        ArrayList<EntityActor> inRange = ai.findClosestEnemy(center, enemy, 5 * 24);
        ArrayList<EntityActor> outOfRange = ai.findClosestEnemy(center, enemy, 2 * 24);

        assertTrue("an enemy 3 cells away is within 5 cells", inRange.contains(near));
        assertFalse("but not within 2 cells", outOfRange.contains(near));
    }

    @Test
    public void aircraftDrawAboveGroundLayers() {
        AIPlayer ai = newAi(new World("forest-path"));
        EntityAirField af = new EntityAirField(new Pos(30, 30));
        af.owner = ai;
        EntityDrone drone = newDrone(ai, 0, 0);
        drone.renderEntity();

        drone.launchFrom(af);
        assertEquals("parked on the runway: above the air field", EntityAircraft.VIEW_ORDER_GROUND,
                drone.getImageView().getViewOrder(), 0.0);
        assertTrue("still above buildings and ground units (view order 0)", drone.getImageView().getViewOrder() < 0);

        int ticks = 0;
        while (!drone.airborne && ticks++ < 500) {
            drone.updateEntity(16);
        }
        assertEquals("in the air: on top of everything", EntityAircraft.VIEW_ORDER_AIRBORNE,
                drone.getImageView().getViewOrder(), 0.0);
    }

    @Test
    public void aircraftSpeedsNeverTeleport() {
        AIPlayer ai = newAi(new World("forest-path"));
        EntityAircraft drone = newDrone(ai, 40, 40);
        assertTrue("under a third of a cell per tick", drone.getFlySpeed() <= 24.0 / 4);
    }
}
