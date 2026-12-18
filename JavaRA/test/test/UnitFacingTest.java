package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.infantry.EntityDog;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/**
 * Units face the way they run, diagonals included. Paths used to be straight
 * steps only, so a unit heading north-west zig-zagged and its facing flipped
 * between north and west every cell.
 */
public class UnitFacingTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private static final String[] NAMES = { "N", "NW", "W", "SW", "S", "SE", "E", "NE" };
    private static final int[][] DIR = { { 0, -1 }, { -1, -1 }, { -1, 0 }, { -1, 1 }, { 0, 1 }, { 1, 1 }, { 1, 0 }, { 1, -1 } };

    private void checkAllDirections(boolean dog) {
        for (int k = 0; k < 8; k++) {
            World w = new World("forest-path");
            AIPlayer ai = new AIPlayer(w, "NormalAI", Alignment.SOVIET, Color.RED);
            EntityInfantry u = dog ? new EntityDog(new Pos(20, 20)) : new EntityRifleTrooper(new Pos(20, 20));
            u.owner = ai;
            ai.entities.add(u);
            u.renderEntity();
            // Settle on a cell first, as units in the game always are.
            u.moveTo(new Pos(20, 20));
            for (int i = 0; i < 120; i++) {
                u.updateEntity(16);
            }
            int fromX = u.getCellPos().getCellX(), fromY = u.getCellPos().getCellY();

            u.moveTo(new Pos(fromX + DIR[k][0] * 5, fromY + DIR[k][1] * 5));
            String who = dog ? "dog" : "soldier";
            int moving = 0, facingK = 0;
            double px = u.getPos().getX(), py = u.getPos().getY();
            for (int i = 0; i < 150; i++) {
                u.updateEntity(16);
                double dx = u.getPos().getX() - px, dy = u.getPos().getY() - py;
                px = u.getPos().getX();
                py = u.getPos().getY();
                if (Math.abs(dx) < 0.01 && Math.abs(dy) < 0.01) {
                    continue;
                }
                moving++;
                int stepDir = cr0s.javara.util.RotationUtil.quantizeFacings(
                        cr0s.javara.util.RotationUtil.getRotationFromXY(0, 0, dx, dy), 8) % 8;
                assertEquals(who + " running " + NAMES[k] + ": faces " + NAMES[u.currentFacing] + " while moving " + NAMES[stepDir],
                        stepDir, u.currentFacing);
                if (u.currentFacing == k) {
                    facingK++;
                }
            }
            assertTrue(who + " moved", moving > 0);
            assertTrue(who + " running " + NAMES[k] + " faced that way " + facingK + " of " + moving + " ticks",
                    facingK * 4 >= moving * 3);
        }
    }

    @Test
    public void dogFacesTheWayItRuns() {
        checkAllDirections(true);
    }

    @Test
    public void soldierFacesTheWayItRuns() {
        checkAllDirections(false);
    }
}
