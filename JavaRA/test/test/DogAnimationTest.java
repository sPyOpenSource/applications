package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.entity.infantry.EntityDog;
import cr0s.javara.entity.infantry.EntityInfantry;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.Sequence;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Dogs play their own sprite's frames, at a pace that matches how fast they run. */
public class DogAnimationTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = EntityInfantry.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private EntityDog newDog() {
        AIPlayer ai = new AIPlayer(new World("forest-path"), "NormalAI", Alignment.SOVIET, Color.RED);
        EntityDog dog = new EntityDog(new Pos(20, 20));
        dog.owner = ai;
        ai.entities.add(dog);
        dog.renderEntity();
        return dog;
    }

    @Test
    public void runningWestShowsOnlyTheWestRunFrames() throws Exception {
        EntityDog dog = newDog();
        dog.currentFacing = 2; // west
        Field cur = EntityInfantry.class.getDeclaredField("currentSequence");
        cur.setAccessible(true);
        Sequence run = (Sequence) field(dog, "runSequence");

        Set<Integer> seen = new HashSet<>();
        int changes = 0, last = -1;
        for (int i = 0; i < 60; i++) {
            cur.set(dog, run);
            dog.updateEntity(16);
            int f = run.imageIndex();
            seen.add(f);
            if (f != last) {
                changes++;
                last = f;
            }
        }
        // dog.shp: run frames start at 8, six per facing; west is facing 2.
        for (int f : seen) {
            assertTrue("west run frame " + f, f >= 8 + 2 * 6 && f < 8 + 3 * 6);
        }
        assertEquals("all six run frames used", 6, seen.size());
        assertTrue("about one frame every 2 ticks, got " + changes + " a second", changes >= 25 && changes <= 35);
    }

    @Test
    public void everySequenceIsInsideTheDogSprite() throws Exception {
        EntityDog dog = newDog();
        ArrayList<Sequence> all = new ArrayList<>();
        all.add((Sequence) field(dog, "standSequence"));
        all.add((Sequence) field(dog, "runSequence"));
        all.add((Sequence) field(dog, "attackingSequence"));
        @SuppressWarnings("unchecked") ArrayList<Sequence> idles = (ArrayList<Sequence>) field(dog, "idleSequences");
        @SuppressWarnings("unchecked") ArrayList<Sequence> deaths = (ArrayList<Sequence>) field(dog, "deathSequences");
        all.addAll(idles);
        all.addAll(deaths.subList(0, deaths.size() - 1)); // the last is the shared Tesla shock
        assertTrue("a death for each kind of hit (1-6)", deaths.size() >= 6);
        for (Sequence s : all) {
            for (int facing = 0; facing < 8; facing++) {
                s.setFacing(facing);
                assertTrue("frame " + s.imageIndex() + " inside the 268-frame dog sprite", s.imageIndex() < 268);
            }
        }
    }

    @Test
    public void dogIsFasterThanASoldierButNotABlur() {
        float dog = newDog().getMoveSpeed();
        float soldier = new EntityRifleTrooper(new Pos(5, 5)).getMoveSpeed();
        assertTrue(dog > soldier);
        assertTrue("dog speed " + dog, dog <= 1.5f);
    }
}
