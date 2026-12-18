package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.building.common.EntityPowerPlant;
import cr0s.javara.entity.building.common.EntityConcreteWall;
import cr0s.javara.entity.infantry.EntityEngineer;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.BuildingCapture;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Engineers take over enemy buildings. */
public class EngineerCaptureTest {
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

    private void newSides() {
        world = new World("forest-path");
        me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        if (!world.getPlayers().contains(me)) world.getPlayers().add(me);
        if (!world.getPlayers().contains(enemy)) world.getPlayers().add(enemy);
    }

    private EntityPowerPlant enemyPlant() {
        EntityPowerPlant plant = new EntityPowerPlant(new Pos(20, 20));
        plant.owner = enemy;
        enemy.entities.add(plant);
        enemy.getBase().addBuilding(plant);
        return plant;
    }

    private EntityEngineer engineerNextTo(EntityPowerPlant plant) {
        Pos c = plant.getPosition();
        EntityEngineer eng = new EntityEngineer(new Pos(c.getX() - 24 - 25, c.getY() - 19.5));
        eng.owner = me;
        me.entities.add(eng);
        eng.renderEntity();
        return eng;
    }

    @Test
    public void engineerCapturesEnemyBuilding() {
        newSides();
        EntityPowerPlant plant = enemyPlant();
        EntityEngineer eng = engineerNextTo(plant);
        assertEquals("capture chosen for buildings", "capture",
                eng.getAttackStrategy().chooseArmamentForTarget(new Target(plant)).name);

        eng.currentFacing = eng.getMaxFacings() * 3 / 4; // east, facing the building
        eng.getAttackStrategy().doAttack(new Target(plant));
        for (int i = 0; i < 5 && plant.owner != me; i++) {
            eng.updateEntity(16);
        }

        assertSame("building switched sides", me, plant.owner);
        assertTrue(me.getBase().getBuildings().contains(plant));
        assertTrue(me.entities.contains(plant));
        assertFalse("no longer the enemy's", enemy.getBase().getBuildings().contains(plant));
        assertFalse(enemy.entities.contains(plant));
        assertFalse("not destroyed", plant.isDead());
        assertTrue("engineer used up", eng.isDead());
        assertFalse(me.entities.contains(eng));
    }

    @Test
    public void noCaptureOfWallsOwnBuildingsOrByOthers() {
        newSides();
        EntityEngineer eng = engineerNextTo(enemyPlant());

        EntityConcreteWall wall = new EntityConcreteWall(new Pos(30, 30));
        wall.owner = enemy;
        assertFalse("walls can't be captured", BuildingCapture.canCapture(eng, wall));

        EntityPowerPlant mine = new EntityPowerPlant(new Pos(40, 40));
        mine.owner = me;
        assertFalse("own buildings can't be captured", BuildingCapture.capture(eng, mine));
        assertFalse(eng.isDead());

        EntityRifleTrooper rifle = new EntityRifleTrooper(new Pos(5, 5));
        rifle.owner = enemy;
        assertEquals("rifle for soldiers", "primary",
                eng.getAttackStrategy().chooseArmamentForTarget(new Target(rifle)).name);
    }
}
