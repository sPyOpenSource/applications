package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.ai.Squad;
import cr0s.javara.ai.states.GroundDefendState;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.china.EntityHacker;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Attack staging, base defence and economy planning of the AI. */
public class AIPlayerTacticsTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private AIPlayer newAi(World world) {
        AIPlayer ai = new AIPlayer(world, "TestAI", Alignment.SOVIET, Color.RED);
        ai.setSpawn(new Pos(10, 10));
        return ai;
    }

    /** An enemy added straight to the world's players, without spawn(). */
    private AIPlayer newEnemy(World world, AIPlayer ai) {
        AIPlayer enemy = new AIPlayer(world, "EnemyAI", Alignment.ALLIED, Color.BLUE);
        ai.setTeam(new Team());
        enemy.setTeam(new Team());
        world.getPlayers().add(enemy);
        return enemy;
    }

    private EntityRifleTrooper newUnit(AIPlayer owner, int cellX, int cellY) {
        EntityRifleTrooper unit = new EntityRifleTrooper(new Pos(cellX, cellY));
        unit.owner = owner;
        owner.entities.add(unit);
        return unit;
    }

    @Test
    public void heldOrdersKeepTargetButLeaveUnitsIdle() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = newEnemy(world, ai);
        EntityRifleTrooper target = newUnit(enemy, 60, 60);

        Squad squad = new Squad(ai, Squad.SquadType.ASSAULT);
        EntityRifleTrooper unit = newUnit(ai, 20, 20);
        squad.addUnit(unit);

        squad.setHoldOrders(true);
        squad.setTarget(target);

        assertTrue(squad.targetIsValid());
        assertSame(target, squad.getTarget().getTargetEntity());
        assertTrue(unit.isIdle());

        squad.setHoldOrders(false);
        squad.orderAttack(false);

        assertFalse(unit.isIdle());
    }

    @Test
    public void enemyInsideBaseRecruitsIdleUnitsIntoProtection() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = newEnemy(world, ai);
        EntityRifleTrooper intruder = newUnit(enemy, 15, 12);

        ai.getUnitsHangingAroundTheBase().add(newUnit(ai, 12, 10));
        ai.getUnitsHangingAroundTheBase().add(newUnit(ai, 13, 10));

        assertSame(intruder, ai.findBaseThreat());

        ai.scanBaseThreats();

        Squad protection = ai.getSquadOfType(Squad.SquadType.PROTECTION);
        assertNotNull(protection);
        assertTrue(protection.getFsm().getCurrentState() instanceof GroundDefendState);
        assertEquals(2, protection.getLivingCount());
        assertTrue(ai.getUnitsHangingAroundTheBase().isEmpty());
        assertSame(intruder, protection.getTarget().getTargetEntity());
    }

    @Test
    public void enemyFarFromBaseIsNotAThreat() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = newEnemy(world, ai);
        newUnit(enemy, 100, 100);
        ai.getUnitsHangingAroundTheBase().add(newUnit(ai, 12, 10));

        assertNull(ai.findBaseThreat());

        ai.scanBaseThreats();

        assertNull(ai.getSquadOfType(Squad.SquadType.PROTECTION));
        assertEquals(1, ai.getUnitsHangingAroundTheBase().size());
    }

    @Test
    public void protectionSquadStandsDownWhenBaseIsQuiet() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        AIPlayer enemy = newEnemy(world, ai);
        EntityRifleTrooper intruder = newUnit(enemy, 15, 12);
        ai.getUnitsHangingAroundTheBase().add(newUnit(ai, 12, 10));
        ai.getUnitsHangingAroundTheBase().add(newUnit(ai, 13, 10));

        ai.scanBaseThreats();
        Squad protection = ai.getSquadOfType(Squad.SquadType.PROTECTION);
        assertNotNull(protection);

        intruder.setDead();
        for (int i = 0; i < 10 && ai.getSquads().contains(protection); i++) {
            protection.update();
        }

        assertFalse(ai.getSquads().contains(protection));
        assertEquals(2, ai.getUnitsHangingAroundTheBase().size());
    }

    @Test
    public void noExtraHarvestersWithoutARefinery() {
        AIPlayer ai = newAi(new World("forest-path"));

        assertEquals(0, ai.countOwnHarvesters());
        assertFalse(ai.needsMoreHarvesters());
    }

    @Test
    public void hackersStayHomeOutOfSquads() {
        World world = new World("forest-path");
        AIPlayer ai = newAi(world);
        java.util.List<EntityHacker> hackers = new java.util.ArrayList<>();
        for (int i = 0; i < AIPlayer.MAX_HOME_HACKERS + 2; i++) {
            EntityHacker h = new EntityHacker(new Pos(20 + i, 20));
            h.owner = ai;
            ai.entities.add(h);
            hackers.add(h);
        }
        ai.findNewUnits();

        assertEquals(AIPlayer.MAX_HOME_HACKERS, ai.getHomeHackers().size());
        int pooled = 0;
        for (EntityHacker h : hackers) {
            boolean home = ai.getHomeHackers().contains(h);
            boolean squadPool = ai.getUnitsHangingAroundTheBase().contains(h);
            assertFalse("a hacker is either home or in the squad pool", home && squadPool);
            if (squadPool) {
                pooled++;
            }
        }
        assertEquals("extra hackers fight as usual", 2, pooled);
    }
}
