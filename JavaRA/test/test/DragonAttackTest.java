package test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.attack.AttackBase;
import cr0s.javara.entity.aircraft.AttackRun;
import cr0s.javara.combat.attack.ICanAttack;
import cr0s.javara.entity.aircraft.Dragon;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Order;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

public class DragonAttackTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    /** An enemy rifleman {@code cellsAway} cells east of the dragon's cell. */
    private static EntityRifleTrooper enemyTarget(World world, AIPlayer ai, int cellsAway) {
        AIPlayer enemy = new AIPlayer(world, "Enemy", Alignment.ALLIED, Color.BLUE);
        ai.setTeam(new Team());
        enemy.setTeam(new Team());
        world.getPlayers().add(ai);
        world.getPlayers().add(enemy);
        EntityRifleTrooper target = new EntityRifleTrooper(new Pos(10 + cellsAway, 10));
        target.owner = enemy;
        enemy.entities.add(target);
        return target;
    }
    @Test
    public void dragonIsAnAttackerWithWeapon() {
        World world = new World("forest-path");
        AIPlayer ai = new AIPlayer(world, "AI", Alignment.SOVIET, Color.RED);
        Dragon dragon = new Dragon(new Pos(0, 0));
        dragon.owner = ai;

        assertTrue("dragon should be able to attack", dragon instanceof ICanAttack);
        assertNotNull("dragon should expose an attack strategy", dragon.getAttackStrategy());
        AttackBase strategy = (AttackBase) dragon.getAttackStrategy();
        assertTrue("dragon should have at least one armament", strategy.armaments.size() > 0);
    }

    @Test
    public void resolveAttackOrderQueuesAttackRun() {
        World world = new World("forest-path");
        AIPlayer ai = new AIPlayer(world, "AI", Alignment.SOVIET, Color.RED);
        Dragon dragon = new Dragon(new Pos(10, 10));
        dragon.owner = ai;
        EntityRifleTrooper target = enemyTarget(world, ai, 8);

        dragon.resolveOrder(new Order("Attack", dragon, null, target));
        assertTrue("resolveOrder Attack should queue a strafing attack run",
            dragon.getCurrentActivity() instanceof AttackRun);
    }

    @Test
    public void dragonFiresAtInRangeEnemy() {
        World world = new World("forest-path");
        AIPlayer ai = new AIPlayer(world, "AI", Alignment.SOVIET, Color.RED);
        Dragon dragon = new Dragon(new Pos(10, 10));
        dragon.owner = ai;
        EntityRifleTrooper target = enemyTarget(world, ai, 4);

        AttackBase strategy = (AttackBase) dragon.getAttackStrategy();
        dragon.resolveOrder(new Order("Attack", dragon, null, target));
        assertTrue("attack run should be queued", dragon.getCurrentActivity() instanceof AttackRun);

        // The dragon turns towards the target as it flies before it can fire.
        boolean fired = false;
        for (int i = 0; i < 300 && !fired; i++) {
            dragon.updateEntity(1);
            if (strategy.isReloading()) {
                fired = true;
            }
        }
        assertTrue("dragon should have fired at the enemy (weapon reloading)", fired);
    }
}
