package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.actor.activity.activities.Wait;
import cr0s.javara.entity.actor.activity.activities.harvester.DropResources;
import cr0s.javara.entity.actor.activity.activities.harvester.HarvestResource;
import cr0s.javara.entity.building.common.EntityProc;
import cr0s.javara.entity.vehicle.common.EntityHarvester;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Which harv.shp frame the harvester shows for what it is doing. */
public class HarvesterAnimationTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private EntityHarvester newHarvester() {
        AIPlayer ai = new AIPlayer(new World("forest-path"), "TestAI", Alignment.SOVIET, Color.RED);
        EntityHarvester harv = new EntityHarvester(new Pos(20, 20));
        harv.owner = ai;
        ai.entities.add(harv);
        harv.renderEntity();
        return harv;
    }

    /** Waiting between loads of ore, as HarvestResource does. */
    private static void startScooping(EntityHarvester harv) {
        Wait wait = new Wait(1000);
        wait.queueActivity(new HarvestResource());
        harv.currentActivity = wait;
    }

    @Test
    public void drivingShowsTheFacingFrame() {
        EntityHarvester harv = newHarvester();
        harv.currentFacing = 24;
        assertEquals(24, harv.currentFrameIndex());
    }

    @Test
    public void scoopAnimatesWhileHarvesting() {
        EntityHarvester harv = newHarvester();
        harv.currentFacing = 8; // west: harvesting direction 2, frames 48-55
        startScooping(harv);

        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            harv.updateEntity(16);
            int f = harv.currentFrameIndex();
            assertTrue("west-facing scoop frame, got " + f, f >= 48 && f <= 55);
            seen.add(f);
        }
        assertEquals("cycles through all 8 scoop frames", 8, seen.size());
    }

    @Test
    public void facingJustWestOfNorthUsesNorthScoopFrames() {
        EntityHarvester harv = newHarvester();
        harv.currentFacing = 31; // rounds up to direction 8, which wraps to 0
        startScooping(harv);
        int f = harv.currentFrameIndex();
        assertTrue("north scoop frames are 32-39, got " + f, f >= 32 && f <= 39);
    }

    @Test
    public void unloadingTipsTheBinAtTheRefinery() {
        EntityHarvester harv = newHarvester();
        harv.currentFacing = EntityProc.HARV_FACING;
        harv.currentActivity = new DropResources(harv);

        int first = harv.currentFrameIndex();
        int max = first;
        for (int i = 0; i < 40; i++) {
            int f = harv.currentFrameIndex();
            assertTrue("unloading frames are 96-110, got " + f, f >= 96 && f <= 110);
            max = Math.max(max, f);
            // Tick only the animation: DropResources itself needs a refinery.
            harv.currentActivity = new DropResources(harv) {
                @Override
                public cr0s.javara.entity.actor.activity.Activity tick(cr0s.javara.entity.actor.EntityActor a) {
                    return this;
                }
            };
            harv.updateEntity(16);
        }
        assertEquals(96, first);
        assertTrue("the bin tips all the way up", max >= 105);
    }
}
