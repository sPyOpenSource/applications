package test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.Armament;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.building.common.EntityPowerPlant;
import cr0s.javara.entity.effect.C4Charge;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.entity.infantry.EntityTanya;
import cr0s.javara.gameplay.ProductionQueue;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** One Tanya per player, and her C4. */
public class TanyaTest {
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
        me = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        enemy = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        if (!world.getPlayers().contains(me)) world.getPlayers().add(me);
        if (!world.getPlayers().contains(enemy)) world.getPlayers().add(enemy);
    }

    @Test
    public void onlyOneTanyaPerPlayer() {
        newSides();
        ProductionQueue q = me.getBase().getProductionQueue();
        EntityTanya prototype = new EntityTanya(new Pos(1, 1));
        assertFalse(q.isAtUnitLimit(prototype));

        EntityTanya tanya = new EntityTanya(new Pos(10, 10));
        tanya.owner = me;
        me.entities.add(tanya);
        assertTrue("one alive: can't train another", q.isAtUnitLimit(prototype));

        q.startBuildingActor(prototype, null);
        assertFalse("training refused", q.getCurrentInfantryProduction().isBuilding());

        assertFalse("other players unaffected", enemy.getBase().getProductionQueue().isAtUnitLimit(prototype));
        assertFalse("other units unaffected", q.isAtUnitLimit(new EntityRifleTrooper(new Pos(1, 1))));

        tanya.setDead();
        assertFalse("after she dies, a new one can be trained", q.isAtUnitLimit(prototype));
    }

    @Test
    public void c4DestroysBuildingButNotInfantry() {
        newSides();
        EntityPowerPlant plant = new EntityPowerPlant(new Pos(20, 20));
        plant.owner = enemy;
        enemy.entities.add(plant);
        enemy.getBase().getBuildings().add(plant);

        Pos c = plant.getPosition();
        EntityTanya tanya = new EntityTanya(new Pos(c.getX() - 24 - 25, c.getY() - 19.5));
        tanya.owner = me;
        me.entities.add(tanya);
        tanya.renderEntity();

        EntityRifleTrooper soldier = new EntityRifleTrooper(new Pos(c.getX() + 100, c.getY()));
        soldier.owner = enemy;
        enemy.entities.add(soldier);
        assertEquals("grenades for soldiers", "primary",
                tanya.getAttackStrategy().chooseArmamentForTarget(new Target(soldier)).name);
        Armament c4 = tanya.getAttackStrategy().chooseArmamentForTarget(new Target(plant));
        assertEquals("C4 for buildings", "c4", c4.name);

        // Face the building (east) and plant.
        tanya.currentFacing = tanya.getMaxFacings() * 3 / 4;
        tanya.getAttackStrategy().doAttack(new Target(plant));
        C4Charge charge = null;
        for (int i = 0; i < 10 && charge == null; i++) {
            tanya.updateEntity(16);
            for (Entity e : me.entities) {
                if (e instanceof C4Charge) charge = (C4Charge) e;
            }
        }
        assertNotNull("C4 planted", charge);
        assertFalse("not yet: the fuse burns", plant.isDead());

        for (int i = 0; i < C4Charge.FUSE_TICKS + 2; i++) {
            charge.updateEntity(16);
        }
        assertTrue("building destroyed", plant.isDead() || plant.getHp() <= 0);
        assertFalse("charge gone", me.entities.contains(charge));
    }
}
