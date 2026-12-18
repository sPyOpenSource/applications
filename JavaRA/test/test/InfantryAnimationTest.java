package test;

import static org.junit.Assert.assertTrue;

import java.lang.reflect.Field;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.image.Image;
import javafx.scene.paint.Color;

/** Soldiers animate at a natural pace at the game's 60 ticks a second. */
public class InfantryAnimationTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    @Test
    public void runCycleIsAboutTenFramesASecond() throws Exception {
        AIPlayer ai = new AIPlayer(new World("forest-path"), "NormalAI", Alignment.SOVIET, Color.RED);
        EntityRifleTrooper rifle = new EntityRifleTrooper(new Pos(20, 20));
        rifle.owner = ai;
        ai.entities.add(rifle);
        rifle.renderEntity();

        Field cur = EntityInfantry.class.getDeclaredField("currentSequence");
        Field run = EntityInfantry.class.getDeclaredField("runSequence");
        cur.setAccessible(true);
        run.setAccessible(true);

        int changes = 0;
        Image last = rifle.getImageView().getImage();
        for (int i = 0; i < 60; i++) { // one second
            cur.set(rifle, run.get(rifle)); // keep running in place
            rifle.updateEntity(16);
            Image now = rifle.getImageView().getImage();
            if (now != last) {
                changes++;
                last = now;
            }
        }
        assertTrue("about 10 frames a second, got " + changes, changes >= 6 && changes <= 14);
    }
}
