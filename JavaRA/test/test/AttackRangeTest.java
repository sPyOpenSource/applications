package test;

import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityRocketTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Long-range units stop at their weapon range instead of walking up to the target. */
public class AttackRangeTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    @Test
    public void rocketTrooperStopsAtRange() {
        World world = new World("forest-path");
        AIPlayer me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        AIPlayer enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        if (!world.getPlayers().contains(me)) world.getPlayers().add(me);
        if (!world.getPlayers().contains(enemy)) world.getPlayers().add(enemy);

        // Open ground on forest-path near the ore field west of the road.
        EntityRocketTrooper rocket = new EntityRocketTrooper(new Pos(14, 30));
        rocket.owner = me;
        me.entities.add(rocket);
        rocket.renderEntity();
        EntityRifleTrooper foe = new EntityRifleTrooper(new Pos(26, 30));
        foe.owner = enemy;
        enemy.entities.add(foe);
        foe.renderEntity();

        float range = rocket.getAttackStrategy().getMaxRange();
        double start = rocket.getPosition().distanceTo(foe.getPosition()) / 24;
        rocket.getAttackStrategy().attackTarget(new Target(foe), false, true);

        double firedFrom = -1;
        for (int i = 0; i < 3000 && firedFrom < 0; i++) {
            rocket.updateEntity(16);
            if (rocket.getAttackStrategy().armaments.get(0).isReloading()) {
                firedFrom = rocket.getPosition().distanceTo(foe.getPosition()) / 24;
            }
        }
        assertTrue("fired (started " + start + " cells away)", firedFrom > 0);
        assertTrue("fired from range " + range + ", at " + firedFrom + " cells", firedFrom <= range);
        assertTrue("didn't walk up to the target: fired at " + firedFrom + " cells, range " + range,
                firedFrom >= range - 2);
    }
}
