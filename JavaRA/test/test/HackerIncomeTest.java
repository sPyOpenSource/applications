package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.actor.activity.activities.Wait;
import cr0s.javara.entity.infantry.china.EntityHacker;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Hackers standing still earn money for their owner. */
public class HackerIncomeTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private AIPlayer ai;

    private EntityHacker newHacker() {
        ai = new AIPlayer(new World("forest-path"), "TestAI", Alignment.SOVIET, Color.RED);
        EntityHacker h = new EntityHacker(new Pos(20, 20));
        h.owner = ai;
        ai.entities.add(h);
        h.renderEntity();
        return h;
    }

    @Test
    public void idleHackerEarnsCash() {
        EntityHacker h = newHacker();
        int before = ai.base.getCash();
        int ticks = EntityHacker.HACK_SETUP_TICKS + 3 * EntityHacker.HACK_INTERVAL_TICKS;
        for (int i = 0; i < ticks; i++) {
            h.currentActivity = null; // stays put; ignore idle wandering
            h.updateEntity(16);
        }
        assertTrue(h.isHacking());
        assertEquals(3 * EntityHacker.HACK_CASH, ai.base.getCash() - before);
        assertEquals(3 * EntityHacker.HACK_CASH, h.getTotalHacked());
    }

    @Test
    public void busyHackerEarnsNothing() {
        EntityHacker h = newHacker();
        int before = ai.base.getCash();
        for (int i = 0; i < EntityHacker.HACK_SETUP_TICKS + 2 * EntityHacker.HACK_INTERVAL_TICKS; i++) {
            h.currentActivity = new Wait(1000); // busy, e.g. moving
            h.updateEntity(16);
        }
        assertFalse(h.isHacking());
        assertEquals(before, ai.base.getCash());
    }
}
