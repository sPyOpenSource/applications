package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.Warhead;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.building.soviet.EntityTeslaCoil;
import cr0s.javara.entity.effect.Explosion;
import cr0s.javara.entity.effect.SmokeOnUnit;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** Hit effects, smoke and fire stay on screen long enough to be seen. */
public class DamageEffectDurationTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    private static AIPlayer player(World world) {
        AIPlayer p = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        p.setTeam(new Team());
        return p;
    }

    private static long count(World world, Class<?> type) {
        return world.getEffects().stream().filter(e -> type.isInstance(e) && !e.isDead()).count();
    }

    @Test
    public void explosionPlaysThreeTicksPerFrame() {
        Explosion e = new Explosion(new Pos(20, 20), "veh-hit2.shp");
        int ticks = 0;
        while (!e.isDead() && ticks < 10000) {
            e.updateEntity(16);
            ticks++;
        }
        assertTrue("took " + ticks + " ticks", ticks >= 3 * 5);
        assertEquals(0, ticks % Explosion.TICKS_PER_FRAME);
    }

    @Test
    public void vehicleSmokeLastsWhileDamagedAndStopsWhenRepaired() {
        World world = new World("forest-path");
        AIPlayer me = player(world);
        EntityHeavyTank tank = new EntityHeavyTank(new Pos(25, 20));
        tank.owner = me;
        me.entities.add(tank);

        tank.giveDamage(null, tank.getMaxHp() * 2 / 3, new Warhead());
        assertEquals(1, count(world, SmokeOnUnit.class));
        Entity smoke = world.getEffects().get(0);
        for (int i = 0; i < 1000; i++) {   // well past the old 250-tick limit
            smoke.updateEntity(16);
        }
        assertFalse("smoke still on a damaged tank", smoke.isDead());

        tank.setHp(tank.getMaxHp());      // repaired
        smoke.updateEntity(16);
        assertTrue("smoke gone once repaired", smoke.isDead());
    }

    @Test
    public void buildingFireKeepsBurning() {
        World world = new World("forest-path");
        AIPlayer me = player(world);
        // Fires are random per cell; try a few buildings until one catches.
        for (int attempt = 0; attempt < 20 && count(world, SmokeOnUnit.class) == 0; attempt++) {
            EntityTeslaCoil coil = new EntityTeslaCoil(new Pos(20, 20 + attempt * 3));
            coil.owner = me;
            me.entities.add(coil);
            coil.giveDamage(null, coil.getMaxHp() * 2 / 3, new Warhead());
        }
        assertTrue("a damaged building caught fire", count(world, SmokeOnUnit.class) > 0);
        for (Entity e : world.getEffects()) {
            if (e instanceof SmokeOnUnit) {
                for (int i = 0; i < 1000; i++) {
                    e.updateEntity(16);
                }
                assertFalse("fire still burning", e.isDead());
            }
        }
    }
}
