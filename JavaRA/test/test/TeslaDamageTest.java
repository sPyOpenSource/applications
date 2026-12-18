package test;

import static org.junit.Assert.assertTrue;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.combat.Projectile;
import cr0s.javara.combat.weapon.WeaponTeslaZap;
import cr0s.javara.entity.building.soviet.EntityTeslaCoil;
import cr0s.javara.entity.vehicle.soviet.EntityHeavyTank;
import cr0s.javara.entity.infantry.EntityRifleTrooper;
import cr0s.javara.gameplay.Team;
import cr0s.javara.gameplay.Team.Alignment;
import cr0s.javara.order.Target;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;
import javafx.scene.paint.Color;

/** A Tesla zap hurts what it hits. */
public class TeslaDamageTest {
    @BeforeClass
    public static void startJavaFx() {
        FxTestSupport.ensureStarted();
    }

    @AfterClass
    public static void stopJavaFx() {
        FxTestSupport.shutdown();
    }

    @Test
    public void zapDamagesTarget() {
        World world = new World("forest-path");
        AIPlayer me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        AIPlayer enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        if (!world.getPlayers().contains(me)) world.getPlayers().add(me);
        if (!world.getPlayers().contains(enemy)) world.getPlayers().add(enemy);

        EntityTeslaCoil coil = new EntityTeslaCoil(new Pos(20, 20));
        coil.owner = me;
        me.entities.add(coil);

        EntityHeavyTank tank = new EntityHeavyTank(new Pos(25, 20));
        tank.owner = enemy;
        enemy.entities.add(tank);
        EntityRifleTrooper soldier = new EntityRifleTrooper(new Pos(25, 23));
        soldier.owner = enemy;
        enemy.entities.add(soldier);

        world.blockingEntityMap.occupyForMobileEntity(tank);
        world.blockingEntityMap.occupyForMobileEntity(soldier);

        for (cr0s.javara.entity.actor.EntityActor victim : new cr0s.javara.entity.actor.EntityActor[] { tank, soldier }) {
            int before = victim.getHp();
            Projectile zap = new WeaponTeslaZap().createProjectile(0, coil.getPosition(), coil,
                    victim.getPosition(), new Target(victim));
            zap.owner = me;
            me.entities.add(zap);
            for (int i = 0; i < 12; i++) {
                zap.updateEntity(16);
            }
            assertTrue(victim.getClass().getSimpleName() + " damaged: " + before + " -> " + victim.getHp(),
                    victim.getHp() < before || victim.isDead());
        }
    }

    /** As in the game: the coil's owner is ticked before the victim's owner. */
    @Test
    public void zapDamagesLaterPlayersUnitsInWorldTicks() {
        World world = new World("forest-path");
        AIPlayer me = new AIPlayer(world, "NormalAI", Alignment.SOVIET, Color.RED);
        AIPlayer enemy = new AIPlayer(world, "NormalAI", Alignment.ALLIED, Color.BLUE);
        me.setTeam(new Team());
        enemy.setTeam(new Team());
        world.getPlayers().remove(me);
        world.getPlayers().remove(enemy);
        world.getPlayers().add(me);    // ticked first
        world.getPlayers().add(enemy); // ticked second

        EntityTeslaCoil coil = new EntityTeslaCoil(new Pos(20, 20));
        coil.owner = me;
        me.entities.add(coil);
        EntityHeavyTank tank = new EntityHeavyTank(new Pos(25, 20));
        tank.owner = enemy;
        enemy.entities.add(tank);
        tank.renderEntity();

        int before = tank.getHp();
        Projectile zap = new WeaponTeslaZap().createProjectile(0, coil.getPosition(), coil,
                tank.getPosition(), new Target(tank));
        zap.owner = me;
        me.entities.add(zap);
        for (int i = 0; i < 3; i++) {
            world.handle(0);
        }
        assertTrue("tank damaged: " + before + " -> " + tank.getHp(), tank.getHp() < before || tank.isDead());
    }
}
