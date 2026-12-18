package test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.building.common.EntityConcreteWall;
import cr0s.javara.entity.building.common.EntityPowerPlant;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** The last side standing wins. */
public class VictoryTest {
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

    private void checkFor(int ticks) {
        for (int i = 0; i < ticks; i++) {
            world.checkVictory();
        }
    }

    @Test
    public void lastSideStandingWins() {
        newSides();
        EntityPowerPlant myPlant = new EntityPowerPlant(new Pos(10, 10));
        myPlant.owner = me;
        me.entities.add(myPlant);
        EntityRifleTrooper foe = new EntityRifleTrooper(new Pos(40, 40));
        foe.owner = enemy;
        enemy.entities.add(foe);

        checkFor(World.VICTORY_CHECK_INTERVAL * 3);
        assertFalse("both still have something", world.isGameOver());

        foe.setDead();
        checkFor(World.VICTORY_CHECK_INTERVAL);
        assertTrue(world.isGameOver());
        assertSame(me, world.getWinner());
        assertTrue(world.isDefeated(enemy));
    }

    @Test
    public void wallsDoNotKeepYouInTheGame() {
        newSides();
        EntityRifleTrooper mine = new EntityRifleTrooper(new Pos(10, 10));
        mine.owner = me;
        me.entities.add(mine);
        EntityRifleTrooper foe = new EntityRifleTrooper(new Pos(40, 40));
        foe.owner = enemy;
        enemy.entities.add(foe);
        checkFor(World.VICTORY_CHECK_INTERVAL);

        foe.setDead();
        EntityConcreteWall wall = new EntityConcreteWall(new Pos(41, 41));
        wall.owner = enemy;
        enemy.entities.add(wall);
        checkFor(World.VICTORY_CHECK_INTERVAL);
        assertTrue("only a wall left: defeated", world.isGameOver());
        assertSame(me, world.getWinner());
    }

    @Test
    public void noOneLosesBeforeTheyStart() {
        newSides();
        EntityRifleTrooper mine = new EntityRifleTrooper(new Pos(10, 10));
        mine.owner = me;
        me.entities.add(mine);
        // The enemy hasn't placed anything yet (e.g. its MCV is still coming).
        checkFor(World.VICTORY_CHECK_INTERVAL * 3);
        assertFalse(world.isGameOver());
        assertNull(world.getWinner());
    }
}
